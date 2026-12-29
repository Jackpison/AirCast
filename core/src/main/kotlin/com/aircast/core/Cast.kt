package com.aircast.core

import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.ArrayDeque
import javax.net.ssl.SSLSocket

/**
 * AirCast's own screen sharing protocol, spoken by the web page, the phone app and another TV.
 *
 * It is a WebSocket over TLS. Text messages are JSON control messages; binary messages are media:
 * `kind(1) flags(1) zero(2) pts in microseconds(8, big endian) payload`.
 * Video is H.264 or HEVC in Annex B form with parameter sets in every key frame, or VP8.
 * Audio is interleaved s16le PCM.
 */
object Cast {
    const val PATH = "/cast"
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

/** Receives what one connected sender sends. Called on that connection's thread. */
interface CastSink {
    fun onVideoFormat(format: Cast.VideoFormat)
    fun onAudioFormat(format: Cast.AudioFormat)
    fun onVideo(ptsUs: Long, key: Boolean, data: ByteArray)
    fun onAudio(ptsUs: Long, pcm: ByteArray)
    fun onEnd()
}

/** The TV's end of a cast connection. */
class CastSession internal constructor(private val socket: WebSocket, val id: String, val name: String, val kind: String) {
    val address get() = socket.remoteAddress

    fun requestKeyFrame() = say(JSONObject().put("type", "keyframe"))

    fun end(reason: String) {
        say(JSONObject().put("type", "bye").put("reason", reason))
        socket.close()
    }

    private fun say(o: JSONObject) { runCatching { socket.send(o.toString()) } }
}

class CastReceiver(
    private val access: AccessControl,
    /** Starts showing a sender, or returns null when there is no room. */
    private val open: (CastSession) -> CastSink?,
) {
    /** Runs one connection to its end. */
    fun serve(ws: WebSocket) {
        ws.setReadTimeout(HELLO_TIMEOUT)
        val hello = (ws.receive() as? WebSocket.Text)?.let { json(it.text) } ?: return
        if (hello.optString("type") != "hello" || hello.optInt("version") != Cast.VERSION) {
            return refuse(ws, "Update AirCast on both devices")
        }
        val id = hello.optString("id").take(64)
        val name = hello.optString("name").take(60).ifBlank { "Unknown device" }
        if (id.length < 16) return refuse(ws, "Missing device id")
        if (!authorize(ws, id, name)) return
        val session = CastSession(ws, id, name, hello.optString("kind"))
        val sink = open(session) ?: return refuse(ws, "The TV is already showing its maximum number of screens")
        try {
            ws.send(JSONObject().put("type", "ok").toString())
            ws.setReadTimeout(SILENCE_TIMEOUT)
            hello.optJSONObject("video")?.let(Cast::videoFormat)?.let(sink::onVideoFormat)
            hello.optJSONObject("audio")?.let(Cast::audioFormat)?.let(sink::onAudioFormat)
            while (true) when (val m = ws.receive() ?: break) {
                is WebSocket.Binary -> {
                    val p = Cast.decode(m.data) ?: continue
                    if (p.kind == Cast.VIDEO) sink.onVideo(p.ptsUs, p.key, p.data)
                    else if (p.kind == Cast.AUDIO) sink.onAudio(p.ptsUs, p.data)
                }
                is WebSocket.Text -> {
                    val o = json(m.text) ?: continue
                    when (o.optString("type")) {
                        "video" -> Cast.videoFormat(o)?.let(sink::onVideoFormat)
                        "audio" -> Cast.audioFormat(o)?.let(sink::onAudioFormat)
                        "bye" -> break
                    }
                }
            }
        } catch (e: IOException) {
            // The sender vanished; onEnd below tidies up.
        } finally {
            sink.onEnd()
        }
    }

    private fun authorize(ws: WebSocket, id: String, name: String): Boolean {
        if (access.mode == AccessMode.OPEN || access.isKnown(id)) return true
        if (access.mode == AccessMode.ASK) {
            ws.send(JSONObject().put("type", "wait").toString())
            if (access.ask(id, name, "AirCast", 30_000)) return true
            refuse(ws, "The TV did not allow this device")
            return false
        }
        ws.setReadTimeout(120_000)
        repeat(5) { attempt ->
            if (access.isLocked) { refuse(ws, "Too many wrong PINs. Try again in a minute"); return false }
            access.showPin()
            ws.send(JSONObject().put("type", "pin").put("retry", attempt > 0).toString())
            val reply = (ws.receive() as? WebSocket.Text)?.let { json(it.text) } ?: return false
            if (access.checkPin(id, name, reply.optString("pin"))) return true
        }
        refuse(ws, "Too many wrong PINs. Try again in a minute")
        return false
    }

    private fun refuse(ws: WebSocket, reason: String) {
        runCatching { ws.send(JSONObject().put("type", "no").put("reason", reason).toString()) }
        ws.close()
    }

    private fun json(text: String) = try { JSONObject(text) } catch (e: JSONException) { null }

    private companion object {
        const val HELLO_TIMEOUT = 10_000
        const val SILENCE_TIMEOUT = 20_000
    }
}

/** Sends a screen to an AirCast TV: from the phone app, or relayed from another TV. */
class CastSender(
    private val host: String,
    private val port: Int,
    private val deviceId: String,
    private val deviceName: String,
    private val kind: String,
    /** Certificate seen the first time this TV was used, or null. */
    private val pinnedCertificate: String?,
    private val listener: Listener,
) : Closeable {
    interface Listener {
        fun onCertificate(fingerprint: String) {}
        fun onWaiting() {}
        /** Return the PIN shown on the TV, or null to give up. May block. */
        fun onPin(retry: Boolean): String?
        fun onReady()
        fun onKeyFrameNeeded()
        /** Called once, at the end. [error] is null after a normal stop. */
        fun onClosed(error: String?)
    }

    private val queue = ArrayDeque<ByteArray>()
    private var queuedVideoBytes = 0L
    private var waitingForKey = true
    @Volatile private var socket: WebSocket? = null
    @Volatile private var raw: Socket? = null
    @Volatile private var closed = false
    @Volatile private var ready = false
    @Volatile var sentBytes = 0L
        private set

    val queuedBytes: Long get() = synchronized(queue) { queuedVideoBytes }

    fun start() { Thread(::run, "AirCast-sender").apply { isDaemon = true; start() } }

    private fun run() {
        var error: String? = null
        try {
            val ws = connect()
            socket = ws
            ws.send(JSONObject().put("type", "hello").put("version", Cast.VERSION).put("id", deviceId)
                .put("name", deviceName).put("kind", kind).toString())
            error = listen(ws)
        } catch (e: javax.net.ssl.SSLException) {
            error = if (generateSequence<Throwable>(e) { it.cause }.any { it is java.security.cert.CertificateException }) {
                "This TV's identity has changed. Forget it and connect again if you reinstalled AirCast on it"
            } else "Secure connection failed"
        } catch (e: IOException) {
            error = if (ready) "The connection to the TV was lost" else "Could not reach the TV. Are both on the same Wi-Fi?"
        } finally {
            val stoppedByUs = closed
            close()
            listener.onClosed(if (stoppedByUs) null else error)
        }
    }

    private fun connect(): WebSocket {
        val plain = Socket()
        raw = plain
        plain.connect(InetSocketAddress(host, port), 5000)
        plain.tcpNoDelay = true
        plain.soTimeout = 10_000
        // Keep the kernel's queue short, so that congestion shows up in ours and the bitrate adapts.
        plain.sendBufferSize = 256 * 1024
        val tls = TlsIdentity.pinnedContext(pinnedCertificate) { if (pinnedCertificate == null) listener.onCertificate(it) }
            .socketFactory.createSocket(plain, host, port, true) as SSLSocket
        tls.startHandshake()
        val key = base64(ByteArray(16).also { java.security.SecureRandom().nextBytes(it) })
        tls.outputStream.write(("GET ${Cast.PATH} HTTP/1.1\r\nHost: $host:$port\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray())
        val input = BufferedInputStream(tls.inputStream)
        val head = HttpServer.readHead(input) ?: throw IOException("No answer")
        if (!head.startsWith("HTTP/1.1 101") || !head.contains(WebSocket.acceptKey(key))) throw IOException("Not an AirCast TV")
        plain.soTimeout = 0
        return WebSocket(tls, input, isClient = true)
    }

    private fun listen(ws: WebSocket): String? {
        while (true) {
            val m = ws.receive() ?: return if (ready) "The TV closed the connection" else "The TV did not answer"
            val o = (m as? WebSocket.Text)?.let { runCatching { JSONObject(it.text) }.getOrNull() } ?: continue
            when (o.optString("type")) {
                "wait" -> listener.onWaiting()
                "pin" -> {
                    val pin = listener.onPin(o.optBoolean("retry")) ?: run { closed = true; return null }
                    ws.send(JSONObject().put("type", "pin").put("pin", pin).toString())
                }
                "ok" -> {
                    ready = true
                    Thread({ writeLoop(ws) }, "AirCast-sender-write").apply { isDaemon = true; start() }
                    listener.onReady()
                }
                "keyframe" -> listener.onKeyFrameNeeded()
                "no", "bye" -> return o.optString("reason").ifEmpty { "Stopped on the TV" }
            }
        }
    }

    fun video(format: Cast.VideoFormat) = control(JSONObject().put("type", "video").put("codec", format.codec)
        .put("width", format.width).put("height", format.height))

    fun audio(format: Cast.AudioFormat) = control(JSONObject().put("type", "audio").put("rate", format.rate)
        .put("channels", format.channels))

    private fun control(o: JSONObject) { runCatching { socket?.send(o.toString()) } }

    fun sendVideo(ptsUs: Long, key: Boolean, data: ByteArray) {
        if (!ready || closed) return
        var needKey = false
        synchronized(queue) {
            if (key) waitingForKey = false
            // A stalled link: drop the backlog and restart from a fresh picture rather than fall behind.
            if (!waitingForKey && queuedVideoBytes > MAX_QUEUE) {
                queue.clear(); queuedVideoBytes = 0; waitingForKey = true; needKey = true
            }
            if (!waitingForKey) {
                queue.add(Cast.encode(Cast.VIDEO, key, ptsUs, data))
                queuedVideoBytes += data.size
                (queue as Object).notify()
            }
        }
        if (needKey) listener.onKeyFrameNeeded()
    }

    fun sendAudio(ptsUs: Long, pcm: ByteArray) {
        if (!ready || closed) return
        synchronized(queue) {
            if (queuedVideoBytes > MAX_QUEUE || queue.size > 500) return
            queue.add(Cast.encode(Cast.AUDIO, false, ptsUs, pcm))
            (queue as Object).notify()
        }
    }

    private fun writeLoop(ws: WebSocket) {
        try {
            while (!closed) {
                val next = synchronized(queue) {
                    // Pinging through quiet spells lets the TV tell a still picture from a lost phone.
                    if (queue.isEmpty()) (queue as Object).wait(5000)
                    queue.poll()?.also { if (it[0].toInt() == Cast.VIDEO) queuedVideoBytes -= it.size - 12 }
                }
                if (next == null) { if (!closed) ws.ping() } else { ws.send(next); sentBytes += next.size }
            }
        } catch (e: IOException) {
            ws.close()
        }
    }

    override fun close() {
        if (closed && socket?.isClosed != false) return
        closed = true
        synchronized(queue) { queue.clear(); (queue as Object).notifyAll() }
        val ws = socket
        Thread({ runCatching { ws?.send("{\"type\":\"bye\"}") }; ws?.close(); runCatching { raw?.close() } }, "AirCast-sender-close").start()
    }

    private companion object { const val MAX_QUEUE = 3L * 1024 * 1024 }
}
