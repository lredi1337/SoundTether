package com.soundtether.app.net

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Протокол SoundTether v1 (см. protocol/PROTOCOL.md). */
object Proto {
    const val VERSION = 1
    const val MAGIC: Byte = 0xA7.toByte()
    const val HEADER_SIZE = 16

    const val TYPE_AUDIO: Byte = 1
    const val TYPE_UDP_HELLO: Byte = 2

    const val CODEC_PCM: Byte = 0
    const val CODEC_OPUS: Byte = 1

    const val FRAME_JSON = 1
    const val FRAME_AUDIO = 2

    const val SAMPLE_RATE = 48000
    const val DEFAULT_PORT = 59110
    const val DEFAULT_DISCOVERY_PORT = 59111
    const val DISCOVER_REQUEST = "SOUNDTETHER_DISCOVER 1"

    fun writeHeader(b: ByteArray, type: Byte, codec: Byte, channels: Int, session: Int, seq: Int, ts: Int) {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.BIG_ENDIAN)
        bb.put(0, MAGIC); bb.put(1, type); bb.put(2, codec); bb.put(3, channels.toByte())
        bb.putInt(4, session); bb.putInt(8, seq); bb.putInt(12, ts)
    }

    /** Возвращает заголовок или null, если пакет не наш. */
    fun parseHeader(b: ByteArray, off: Int, len: Int): Header? {
        if (len < HEADER_SIZE || b[off] != MAGIC) return null
        val bb = ByteBuffer.wrap(b, off, len).order(ByteOrder.BIG_ENDIAN)
        return Header(
            type = b[off + 1], codec = b[off + 2], channels = b[off + 3].toInt(),
            session = bb.getInt(off + 4), seq = bb.getInt(off + 8), ts = bb.getInt(off + 12),
        )
    }

    fun codecName(c: Byte) = if (c == CODEC_PCM) "pcm" else "opus"
}

/**
 * Доказательство ключа доступа без его передачи (PROTOCOL.md, «Разрешение на подключение»).
 * HMAC-SHA256 с ключом SHA-256(token) от строки, привязанной к id сервера, nonce, id телефона и IP-адресу ПК,
 * на который телефон подключился. Поддельный сервер в сети не получает ни ключа, ни доказательства,
 * годного для подключения к настоящему ПК.
 */
object AuthProof {
    private const val LABEL = "SoundTether-auth-v1"

    fun compute(token: String, serverId: String, nonce: String, clientId: String, serverIp: String): String {
        val key = java.security.MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"))
        val msg = "$LABEL\n$serverId\n$nonce\n$clientId\n$serverIp"
        return mac.doFinal(msg.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}

data class Header(val type: Byte, val codec: Byte, val channels: Int, val session: Int, val seq: Int, val ts: Int)

/** Параметры потока (сообщение start). */
data class StreamParams(
    val mode: String,          // "speaker" | "mic"
    val codec: Byte,
    val bitrate: Int,
    val frameMs: Int,
    val channels: Int,
    val transport: String,     // "udp" | "tcp"
) {
    val isSpeaker get() = mode == "speaker"
    val isTcp get() = transport == "tcp"
    val frameSamples get() = Proto.SAMPLE_RATE * frameMs / 1000
}
