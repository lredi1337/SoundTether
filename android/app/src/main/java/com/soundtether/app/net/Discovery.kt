package com.soundtether.app.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

data class ServerInfo(
    val name: String,
    val host: String,
    val port: Int,
    val id: String = "",
    val source: Source = Source.Discovered,
) {
    enum class Source { Discovered, Tether, Manual, Usb }
    val key get() = "$host:$port"
}

/** Поиск серверов UDP-broadcast'ом (см. PROTOCOL.md, раздел 1). */
object Discovery {

    /** Один цикл поиска: шлёт запрос и собирает ответы в течение [listenMs]. */
    suspend fun scan(context: Context, discoveryPort: Int, listenMs: Int = 1200): List<ServerInfo> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, ServerInfo>()
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("soundtether-discovery").apply { setReferenceCounted(false) }
        try {
            lock.acquire()
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 200
                val req = Proto.DISCOVER_REQUEST.toByteArray(Charsets.US_ASCII)
                for (addr in broadcastAddresses(context)) {
                    try { sock.send(DatagramPacket(req, req.size, addr, discoveryPort)) } catch (_: Exception) {}
                }
                // USB-модем: интерфейс rndis/ncm не виден в ConnectivityManager, а broadcast в нём
                // доходит не везде — поэтому дополнительно опрашиваем каждый адрес подсети (/24 = 254 пакета).
                val tether = tetherSubnets()
                for (t in tether) for (host in t.hosts()) {
                    try { sock.send(DatagramPacket(req, req.size, host, discoveryPort)) } catch (_: Exception) {}
                }
                val buf = ByteArray(2048)
                val deadline = System.currentTimeMillis() + listenMs
                while (isActive && System.currentTimeMillis() < deadline) {
                    val p = DatagramPacket(buf, buf.size)
                    try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                    try {
                        val o = JSONObject(String(p.data, 0, p.length, Charsets.UTF_8))
                        if (o.optString("t") != "server") continue
                        val host = p.address.hostAddress ?: continue
                        val viaTether = tether.any { it.contains(p.address) }
                        val port = o.optInt("port", Proto.DEFAULT_PORT)
                        if (port !in 1..65535) continue
                        // имя приходит из сети: без переводов строк и управляющих символов, не длиннее 64
                        val name = o.optString("name", host).filter { !it.isISOControl() && Character.getType(it) != Character.FORMAT.toInt() }
                            .trim().take(64).ifEmpty { host }
                        val info = ServerInfo(
                            name = name,
                            host = host,
                            port = port,
                            id = o.optString("id"),
                            source = if (viaTether) ServerInfo.Source.Tether else ServerInfo.Source.Discovered,
                        )
                        found[info.key] = info
                    } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
        } finally {
            try { lock.release() } catch (_: Exception) {}
        }
        found.values.toList()
    }

    /** Подсеть IPv4 на интерфейсе телефона. */
    class Subnet(val iface: String, private val ip: Int, private val prefix: Int) {
        private val mask = if (prefix == 0) 0 else -1 shl (32 - prefix)
        fun contains(a: InetAddress): Boolean {
            val b = (a as? Inet4Address)?.address ?: return false
            return (toInt(b) and mask) == (ip and mask)
        }
        fun hosts(): List<InetAddress> {
            if (prefix < 24) return listOf(toAddr(ip or mask.inv())) // слишком большая сеть — только broadcast
            val net = ip and mask
            // /31 (точка-точка) и /32: широковещательного адреса нет, опрашиваем оба адреса, кроме своего
            if (prefix >= 31) return listOf(net, net or 1).distinct().filter { it != ip }.map(::toAddr)
            val n = mask.inv()
            return (1 until n).map { net or it }.filter { it != ip }.map(::toAddr) + toAddr(net or n)
        }
    }

    private fun toInt(b: ByteArray) = b.fold(0) { acc, x -> (acc shl 8) or (x.toInt() and 0xFF) }
    private fun toAddr(v: Int) = InetAddress.getByAddress(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))

    // Только интерфейсы USB-модема. rmnet_usb* — это мобильная сеть (модем телефона), eth* — Ethernet-адаптер:
    // такие сети находятся обычным широковещательным поиском и не должны называться «кабелем».
    private val TETHER_PREFIXES = listOf("rndis", "ncm", "usb")

    /** Подсети USB-модема (телефон раздаёт интернет по кабелю). */
    fun tetherSubnets(): List<Subnet> {
        val out = mutableListOf<Subnet>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                val name = ni.name ?: continue
                if (!ni.isUp || ni.isLoopback || TETHER_PREFIXES.none { name.startsWith(it) }) continue
                for (ia in ni.interfaceAddresses) {
                    val a = ia.address as? Inet4Address ?: continue
                    out.add(Subnet(name, toInt(a.address), ia.networkPrefixLength.toInt()))
                }
            }
        } catch (_: Exception) {}
        return out
    }

    /** Включён ли сейчас USB-модем. */
    fun isTethering(): Boolean = tetherSubnets().isNotEmpty()

    private fun broadcastAddresses(context: Context): List<InetAddress> {
        val list = mutableListOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            for (net in cm.allNetworks) {
                val lp = cm.getLinkProperties(net) ?: continue
                for (la in lp.linkAddresses) {
                    val a = la.address as? Inet4Address ?: continue
                    if (a.isLoopbackAddress) continue
                    val prefix = la.prefixLength
                    val ip = a.address.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
                    val mask = if (prefix == 0) 0 else -1 shl (32 - prefix)
                    val bc = ip or mask.inv()
                    val bytes = byteArrayOf((bc ushr 24).toByte(), (bc ushr 16).toByte(), (bc ushr 8).toByte(), bc.toByte())
                    list.add(InetAddress.getByAddress(bytes))
                }
            }
        } catch (_: Exception) {}
        // все поднятые интерфейсы, включая те, что не числятся «сетями» Android (модем, точка доступа)
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) ia.broadcast?.let { list.add(it) }
            }
        } catch (_: Exception) {}
        return list.distinct()
    }
}
