package com.audiored.app.net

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
import java.net.SocketTimeoutException

data class ServerInfo(
    val name: String,
    val host: String,
    val port: Int,
    val id: String = "",
    val source: Source = Source.Discovered,
) {
    enum class Source { Discovered, Manual, Usb }
    val key get() = "$host:$port"
}

/** Поиск серверов UDP-broadcast'ом (см. PROTOCOL.md, раздел 1). */
object Discovery {

    /** Один цикл поиска: шлёт запрос и собирает ответы в течение [listenMs]. */
    suspend fun scan(context: Context, discoveryPort: Int, listenMs: Int = 1200): List<ServerInfo> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, ServerInfo>()
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = wifi.createMulticastLock("audiored-discovery").apply { setReferenceCounted(false) }
        try {
            lock.acquire()
            DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 200
                val req = Proto.DISCOVER_REQUEST.toByteArray(Charsets.US_ASCII)
                for (addr in broadcastAddresses(context)) {
                    try { sock.send(DatagramPacket(req, req.size, addr, discoveryPort)) } catch (_: Exception) {}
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
                        val info = ServerInfo(
                            name = o.optString("name", host),
                            host = host,
                            port = o.optInt("port", Proto.DEFAULT_PORT),
                            id = o.optString("id"),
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
        return list.distinct()
    }
}
