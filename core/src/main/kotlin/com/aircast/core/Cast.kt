package com.aircast.core

import java.nio.ByteBuffer
import org.json.JSONException
import org.json.JSONObject

/**
 * AirCast's own screen sharing protocol, spoken by the web page, the phone app and another TV.
 *
 * It is a WebSocket over TLS. Text messages are JSON control messages; binary messages are media:
 * `kind(1) flags(1) zero(2) pts in microseconds(8, big endian) payload`.
 * Video is H.264 or HEVC in Annex B form with parameter sets in every key frame, or VP8.
 * Audio is interleaved s16le PCM.
 */
object Cast {
    /** Reads a message from another device, or returns null. Android's parser follows nesting without a limit until the stack is full. */
    fun json(text: String): JSONObject? = try { JSONObject(text) } catch (_: JSONException) { null } catch (_: StackOverflowError) { null }

    const val PATH = "/cast"
    /** Not 8443: Google's Cast service holds that one on Android TV. */
    const val PORT = 8444
    const val VERSION = 1
    const val VIDEO = 1
    const val AUDIO = 2
    const val FLAG_KEY = 1

    data class VideoFormat(val codec: String, val width: Int, val height: Int)
    data class AudioFormat(val rate: Int, val channels: Int)

    class Packet(val kind: Int, val key: Boolean, val ptsUs: Long, val data: ByteArray)

    fun encode(kind: Int, key: Boolean, ptsUs: Long, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(12 + payload.size).put(kind.toByte()).put((if (key) FLAG_KEY else 0).toByte())
            .putShort(0).putLong(ptsUs).put(payload).array()

    fun decode(message: ByteArray): Packet? {
        if (message.size < 12) return null
        val b = ByteBuffer.wrap(message)
        val kind = b.get().toInt()
        val flags = b.get().toInt()
        b.getShort()
        return Packet(kind, flags and FLAG_KEY != 0, b.getLong(), message.copyOfRange(12, message.size))
    }

    internal val CODECS = setOf("h264", "h265", "vp8")

    internal fun videoFormat(o: JSONObject): VideoFormat? {
        val v = VideoFormat(o.optString("codec"), o.optInt("width"), o.optInt("height"))
        return v.takeIf { it.codec in CODECS && it.width in 16..8192 && it.height in 16..8192 }
    }

    internal fun audioFormat(o: JSONObject): AudioFormat? {
        val a = AudioFormat(o.optInt("rate"), o.optInt("channels"))
        return a.takeIf { it.rate in 8000..96000 && it.channels in 1..2 }
    }
}
