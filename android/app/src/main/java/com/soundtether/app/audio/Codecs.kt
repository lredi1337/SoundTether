package com.soundtether.app.audio

import com.soundtether.app.net.Proto
import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder
import io.github.jaredmdobson.concentus.OpusSignal

const val MAX_FRAME_SAMPLES = 5760 // 120 мс при 48 кГц

interface FrameEncoder {
    val codecId: Byte
    /** pcm — interleaved short, ровно frameSamples на канал. Возвращает длину данных. */
    fun encode(pcm: ShortArray, frameSamples: Int, out: ByteArray, outOff: Int): Int
}

interface FrameDecoder {
    /** Декодирует в interleaved short. Возвращает число сэмплов на канал. */
    fun decode(data: ByteArray, off: Int, len: Int, out: ShortArray): Int
    /** Маскировка потери (PLC). */
    fun conceal(out: ShortArray, frameSamples: Int): Int
}

fun createEncoder(codec: Byte, channels: Int, bitrate: Int, music: Boolean): FrameEncoder =
    if (codec == Proto.CODEC_PCM) PcmCodec(channels) else OpusFrameEncoder(channels, bitrate, music)

fun createDecoder(codec: Byte, channels: Int): FrameDecoder =
    if (codec == Proto.CODEC_PCM) PcmCodec(channels) else OpusFrameDecoder(channels)

class PcmCodec(private val ch: Int) : FrameEncoder, FrameDecoder {
    override val codecId = Proto.CODEC_PCM

    override fun encode(pcm: ShortArray, frameSamples: Int, out: ByteArray, outOff: Int): Int {
        val n = frameSamples * ch
        var o = outOff
        for (i in 0 until n) {
            val s = pcm[i].toInt()
            out[o++] = s.toByte()
            out[o++] = (s shr 8).toByte()
        }
        return n * 2
    }

    override fun decode(data: ByteArray, off: Int, len: Int, out: ShortArray): Int {
        var n = minOf(len / 2, out.size)
        n -= n % ch
        var p = off
        for (i in 0 until n) {
            out[i] = ((data[p].toInt() and 0xFF) or (data[p + 1].toInt() shl 8)).toShort()
            p += 2
        }
        return n / ch
    }

    override fun conceal(out: ShortArray, frameSamples: Int): Int {
        java.util.Arrays.fill(out, 0, frameSamples * ch, 0)
        return frameSamples
    }
}

class OpusFrameEncoder(channels: Int, bitrate: Int, music: Boolean) : FrameEncoder {
    private val enc = OpusEncoder(Proto.SAMPLE_RATE, channels, OpusApplication.OPUS_APPLICATION_RESTRICTED_LOWDELAY).apply {
        setBitrate(bitrate)
        setComplexity(5) // Java-кодек: баланс качества и нагрузки на CPU
        setSignalType(if (music) OpusSignal.OPUS_SIGNAL_MUSIC else OpusSignal.OPUS_SIGNAL_VOICE)
        setUseVBR(true)
        setUseConstrainedVBR(true)
    }
    override val codecId = Proto.CODEC_OPUS

    override fun encode(pcm: ShortArray, frameSamples: Int, out: ByteArray, outOff: Int): Int =
        enc.encode(pcm, 0, frameSamples, out, outOff, out.size - outOff)
}

class OpusFrameDecoder(private val ch: Int) : FrameDecoder {
    private val dec = OpusDecoder(Proto.SAMPLE_RATE, ch)

    override fun decode(data: ByteArray, off: Int, len: Int, out: ShortArray): Int =
        dec.decode(data, off, len, out, 0, out.size / ch, false)

    override fun conceal(out: ShortArray, frameSamples: Int): Int =
        dec.decode(null, 0, 0, out, 0, frameSamples, false)
}
