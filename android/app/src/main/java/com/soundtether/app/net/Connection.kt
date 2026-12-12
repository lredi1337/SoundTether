package com.soundtether.app.net

import android.os.SystemClock
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Управляющее TCP-соединение с сервером: кадры [kind u8][len u16][payload].
 * Чтение — в своём потоке, запись — через очередь в отдельном потоке.
 */
class Connection(
    private val host: String,
    private val port: Int,
    private val listener: Listener,
) {
    interface Listener {
        fun onJson(msg: JSONObject)
        fun onAudioFrame(data: ByteArray, len: Int)
        fun onClosed(reason: String)
    }

    private val socket = Socket()
    private val queue = LinkedBlockingQueue<ByteArray>(512)
    private val closed = AtomicBoolean(false)
    private var reader: Thread? = null
    private var writer: Thread? = null

    @Volatile var lastRxMs = SystemClock.elapsedRealtime(); private set
    val remoteAddress get() = socket.inetAddress

    /** Блокирующее подключение (вызывать не из UI-потока). */
    fun connect(timeoutMs: Int = 3000) {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.connect(InetSocketAddress(host, port), timeoutMs)
        socket.soTimeout = 0
        val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 65536))
        val output = socket.getOutputStream()
        lastRxMs = SystemClock.elapsedRealtime()

        reader = Thread({ readLoop(input) }, "SoundTether-tcp-read").also { it.start() }
        writer = Thread({ writeLoop(output) }, "SoundTether-tcp-write").also { it.start() }
    }

    private fun readLoop(input: DataInputStream) {
        val buf = ByteArray(65536)
        var reason = "closed"
        try {
            while (!closed.get()) {
                val kind = input.readUnsignedByte()
                val len = input.readUnsignedShort()
                input.readFully(buf, 0, len)
                lastRxMs = SystemClock.elapsedRealtime()
                when (kind) {
                    Proto.FRAME_JSON -> {
                        val msg = try { JSONObject(String(buf, 0, len, Charsets.UTF_8)) } catch (e: Exception) { null }
                        if (msg != null) listener.onJson(msg)
                    }
                    Proto.FRAME_AUDIO -> listener.onAudioFrame(buf, len)
                }
            }
        } catch (e: IOException) {
            reason = e.message ?: "io error"
        } catch (e: Exception) {
            reason = e.toString()
        }
        close(reason)
    }

    private fun writeLoop(out: OutputStream) {
        try {
            while (!closed.get()) {
                val f = queue.poll(500, TimeUnit.MILLISECONDS) ?: continue
                out.write(f)
                // склеиваем то, что уже накопилось, в один flush
                while (true) { val n = queue.poll() ?: break; out.write(n) }
                out.flush()
            }
        } catch (e: Exception) {
            close(e.message ?: "write error")
        }
    }

    private fun frame(kind: Int, data: ByteArray, off: Int, len: Int): ByteArray {
        val f = ByteArray(3 + len)
        f[0] = kind.toByte()
        f[1] = (len shr 8).toByte()
        f[2] = len.toByte()
        System.arraycopy(data, off, f, 3, len)
        return f
    }

    fun sendJson(o: JSONObject) {
        if (closed.get()) return
        val b = o.toString().toByteArray(Charsets.UTF_8)
        queue.offer(frame(Proto.FRAME_JSON, b, 0, b.size))
    }

    fun sendAudio(data: ByteArray, len: Int) {
        if (closed.get()) return
        // если очередь забита (плохая связь), старый звук не нужен
        if (!queue.offer(frame(Proto.FRAME_AUDIO, data, 0, len))) { queue.poll(); queue.offer(frame(Proto.FRAME_AUDIO, data, 0, len)) }
    }

    val isClosed get() = closed.get()

    fun close(reason: String = "closed") {
        if (!closed.compareAndSet(false, true)) return
        try { socket.close() } catch (_: Exception) {}
        writer?.interrupt()
        listener.onClosed(reason)
    }

    /** Вежливое закрытие: отправить bye и закрыть. */
    fun bye() {
        if (closed.get()) return
        sendJson(JSONObject().put("t", "bye"))
        Thread.sleep(80)
        close("bye")
    }
}
