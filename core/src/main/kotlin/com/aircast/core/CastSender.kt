package com.aircast.core

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.ArrayDeque
import javax.net.ssl.SSLSocket
import org.json.JSONObject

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
    /** How long the TV may stay silent once it shows the screen. */
    private val silenceMs: Int = 25_000,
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

    /** Control messages (String) and media (ByteArray) in sending order: a format must arrive before its pictures. */
    private val queue = ArrayDeque<Any>()
    private var queuedVideoBytes = 0L
    private var waitingForKey = true
    @Volatile private var socket: WebSocket? = null
    @Volatile private var raw: Socket? = null
    @Volatile private var closed = false
    @Volatile private var ready = false
    @Volatile var sentBytes = 0L
        private set

    /** How many pictures a second the TV asks for. Known once it is ready. */
    @Volatile var fps = 60
        private set

    val queuedBytes: Long get() = synchronized(queue) { queuedVideoBytes }

    fun start() { Thread(::run, "AirCast-sender").apply { isDaemon = true; start() } }

    @Volatile private var certificate = pinnedCertificate

    private fun run() {
        var error: String? = null
        try {
            val ws = connect()
            socket = ws
            ws.send(JSONObject().put("type", "hello").put("version", Cast.VERSION).put("id", idFor(deviceId, certificate.orEmpty()))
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
        val tls = TlsIdentity.pinnedContext(pinnedCertificate) { certificate = it; if (pinnedCertificate == null) listener.onCertificate(it) }
            .socketFactory.createSocket(plain, host, port, true) as SSLSocket
        tls.enabledProtocols = TlsIdentity.modern(tls.supportedProtocols)
        tls.startHandshake()
        val key = base64(ByteArray(16).also { java.security.SecureRandom().nextBytes(it) })
        tls.outputStream.write(("GET ${Cast.PATH} HTTP/1.1\r\nHost: $host:$port\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray())
        val input = BufferedInputStream(tls.inputStream)
        val head = HttpServer.readHead(input) ?: throw IOException("No answer")
        if (!head.startsWith("HTTP/1.1 101") || !head.contains(WebSocket.acceptKey(key))) throw IOException("Not an AirCast TV")
        plain.soTimeout = ANSWER_MS
        return WebSocket(tls, input, isClient = true, wire = plain)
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
                    fps = o.optInt("fps", 60).coerceIn(10, 60)
                    ws.setReadTimeout(silenceMs) // it answers the pings below, so silence means that it is gone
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

    private fun control(o: JSONObject) {
        if (closed) return
        synchronized(queue) { queue.add(o.toString()); (queue as Object).notify() }
    }

    fun sendVideo(ptsUs: Long, key: Boolean, data: ByteArray) {
        if (!ready || closed) return
        var needKey = false
        synchronized(queue) {
            if (key) waitingForKey = false
            // A stalled link: drop the backlog and restart from a fresh picture rather than fall behind.
            if (!waitingForKey && queuedVideoBytes > MAX_QUEUE) {
                queue.removeAll { it is ByteArray }; queuedVideoBytes = 0; waitingForKey = true; needKey = true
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
        val every = silenceMs / 5L
        var pingedAt = 0L
        try {
            while (!closed) {
                // Each side learns from these that the other is still there, however little or much there is to send.
                val now = System.nanoTime() / 1_000_000
                if (pingedAt == 0L || now - pingedAt >= every) { pingedAt = now; ws.ping() }
                val next = synchronized(queue) {
                    if (queue.isEmpty()) (queue as Object).wait(every)
                    queue.poll()?.also { if (it is ByteArray && it[0].toInt() == Cast.VIDEO) queuedVideoBytes -= it.size - 12 }
                }
                when (next) {
                    is String -> ws.send(next)
                    is ByteArray -> { ws.send(next); sentBytes += next.size }
                    else -> Unit
                }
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
        Thread({
            val bye = Thread { runCatching { ws?.send("{\"type\":\"bye\"}") } }.apply { isDaemon = true; start() }
            bye.join(1000) // a TV that is gone takes nothing any more, not even this
            runCatching { raw?.close() }
            ws?.close()
        }, "AirCast-sender-close").start()
    }

    internal companion object {
        private const val MAX_QUEUE = 3L * 1024 * 1024
        private const val ANSWER_MS = 130_000 // somebody may have to find the remote first

        /**
         * What this device calls itself towards one TV. A TV lets known devices in by this name, so every TV hears another one:
         * otherwise whoever runs a false TV could use the name it was told to get into the real one.
         */
        fun idFor(deviceId: String, certificate: String) =
            MessageDigest.getInstance("SHA-256").digest("AirCast $deviceId $certificate".toByteArray()).toHex().take(32)
    }
}
