package com.aircast.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS

class CastTest {
    private class MemoryStore(override var mode: AccessMode) : AccessControl.Store {
        var devices = listOf<KnownDevice>()
        override fun load() = devices
        override fun save(devices: List<KnownDevice>) { this.devices = devices }
    }

    private val store = MemoryStore(AccessMode.OPEN)
    private val access = AccessControl(store)
    private val log = LinkedBlockingQueue<String>()
    private val frames = CopyOnWriteArrayList<ByteArray>()
    private val sessions = LinkedBlockingQueue<CastSession>()
    private val identity = TlsIdentity.create("AirCast test")
    private val receiver = CastReceiver(access) { s ->
        sessions += s
        object : CastSink {
            override fun onVideoFormat(format: Cast.VideoFormat) { log += "video ${format.codec} ${format.width}x${format.height}" }
            override fun onAudioFormat(format: Cast.AudioFormat) { log += "audio ${format.rate}/${format.channels}" }
            override fun onVideo(ptsUs: Long, key: Boolean, data: ByteArray) { frames += data; log += "frame $ptsUs $key ${data.size}" }
            override fun onAudio(ptsUs: Long, pcm: ByteArray) { log += "sound $ptsUs ${pcm.size}" }
            override fun onEnd() { log += "end" }
        }
    }
    private val server = HttpServer(0, identity.serverContext(), onWebSocket = { r, ws -> if (r.path == Cast.PATH) receiver.serve(ws) }) {
        HttpResponse.text(200, "hello ${it.path}")
    }

    @After fun tearDown() = server.close()

    private inner class Client(pin: String? = null, val certificate: String? = null) : CastSender.Listener {
        val ready = CompletableFuture<Unit>()
        val closed = CompletableFuture<String>()
        val keyFrames = LinkedBlockingQueue<Unit>()
        var seenCertificate: String? = null
        val pins = LinkedBlockingQueue<String>().apply { pin?.let { add(it) } }
        val sender = CastSender("127.0.0.1", server.port, "0123456789abcdef", "Phone", "android", certificate, this)
        override fun onCertificate(fingerprint: String) { seenCertificate = fingerprint }
        override fun onPin(retry: Boolean): String? = pins.poll(5, SECONDS)
        override fun onReady() { ready.complete(Unit) }
        override fun onKeyFrameNeeded() { keyFrames += Unit }
        override fun onClosed(error: String?) { closed.complete(error ?: "ok") }
    }

    private fun next() = log.poll(5, SECONDS)

    @Test fun `media crosses an encrypted connection unchanged`() {
        val c = Client()
        c.sender.start()
        c.ready.get(5, SECONDS)
        assertEquals(identity.fingerprint, c.seenCertificate)
        c.sender.video(Cast.VideoFormat("h264", 1920, 1080))
        c.sender.audio(Cast.AudioFormat(48000, 2))
        assertEquals("video h264 1920x1080", next())
        assertEquals("audio 48000/2", next())
        c.sender.sendVideo(5, false, ByteArray(9)) // before any key frame: useless, so never sent
        val big = ByteArray(700_000) { (it * 31).toByte() }
        c.sender.sendVideo(10, true, big)
        c.sender.sendVideo(20, false, ByteArray(100))
        c.sender.sendAudio(30, ByteArray(1920))
        assertEquals("frame 10 true 700000", next())
        assertEquals("frame 20 false 100", next())
        assertEquals("sound 30 1920", next())
        assertArrayEquals(big, frames[0])
        val session = sessions.poll(1, SECONDS)!!
        assertEquals("Phone", session.name)
        session.requestKeyFrame()
        assertNotNull(c.keyFrames.poll(5, SECONDS))
        session.end("Stopped on the TV")
        assertEquals("Stopped on the TV", c.closed.get(5, SECONDS))
        assertEquals("end", next())
    }

    @Test fun `sender can stop by itself`() {
        val c = Client()
        c.sender.start(); c.ready.get(5, SECONDS)
        c.sender.close()
        assertEquals("ok", c.closed.get(5, SECONDS))
        assertEquals("end", next())
    }

    @Test fun `PIN is needed once per device`() {
        store.mode = AccessMode.PIN
        val shown = LinkedBlockingQueue<String>()
        access.onPin = { it?.let(shown::add) }
        val c = Client()
        c.sender.start()
        val pin = shown.poll(5, SECONDS)!!
        c.pins += if (pin == "0000") "1111" else "0000"
        c.pins += pin
        c.ready.get(5, SECONDS)
        c.sender.close(); c.closed.get(5, SECONDS)
        val again = Client()
        again.sender.start(); again.ready.get(5, SECONDS)
        again.sender.close()
    }

    @Test fun `guessing PINs is cut off`() {
        store.mode = AccessMode.PIN
        access.onPin = {}
        val c = Client()
        repeat(6) { c.pins += "x" }
        c.sender.start()
        assertTrue(c.closed.get(10, SECONDS).startsWith("Too many"))
        assertTrue(sessions.isEmpty())
    }

    @Test fun `asking on the TV`() {
        store.mode = AccessMode.ASK
        var answer = false
        access.onAsk = { r -> if (r != null) Thread { r.answer(answer) }.start() }
        val refused = Client()
        refused.sender.start()
        assertTrue(refused.closed.get(5, SECONDS).contains("not allow"))
        access.onAsk = { r -> fail("a refused device may not ask again at once: $r") }
        Client().apply { sender.start(); assertTrue(closed.get(5, SECONDS).contains("not allow")) }
        assertFalse(access.isKnown("0123456789abcdef"))
        answer = true
        access.onAsk = { r -> r?.answer(true) }
        assertTrue(access.ask("another-device-id", "Tablet", "DLNA", 1000))
        assertTrue(access.isKnown("another-device-id"))
    }

    @Test fun `a TV with a different certificate is not trusted`() {
        val c = Client(certificate = "00".repeat(32))
        c.sender.start()
        assertTrue(c.closed.get(5, SECONDS).contains("identity has changed"))
        assertTrue(sessions.isEmpty())
    }

    @Test fun `identity survives saving`() {
        val copy = TlsIdentity.load(identity.encodedKey(), identity.encodedCertificate())
        assertEquals(identity.fingerprint, copy.fingerprint)
        copy.certificate.verify(copy.certificate.publicKey)
        copy.serverContext()
    }

    @Test fun `other websites and rebound names are turned away`() {
        HttpServer(0, onWebSocket = { _, _ -> fail("must not connect") }) { HttpResponse.text(200, "ok") }.use { s ->
            fun ask(vararg headers: String) = Socket("127.0.0.1", s.port).use {
                it.getOutputStream().write(("GET /cast HTTP/1.1\r\n" + headers.joinToString("") { h -> "$h\r\n" } + "Connection: close\r\n\r\n").toByteArray())
                String(it.getInputStream().readBytes()).lines().first()
            }
            assertTrue(ask("Host: evil.example").contains("421"))
            assertTrue(ask("Host: 127.0.0.1:${s.port}").contains("200"))
            assertTrue(ask("Host: 127.0.0.1:${s.port}", "Upgrade: websocket", "Sec-WebSocket-Key: a", "Origin: https://evil.example").contains("403"))
        }
    }
}
