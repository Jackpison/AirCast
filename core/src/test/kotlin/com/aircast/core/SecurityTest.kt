package com.aircast.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.Socket
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit.SECONDS
import kotlin.concurrent.thread

/** What strangers on the network must not be able to do. */
class SecurityTest {
    private class Store(override var mode: AccessMode) : AccessControl.Store {
        private var known = emptyList<KnownDevice>()
        override fun load() = known
        override fun save(devices: List<KnownDevice>) { known = devices }
    }

    private val access = AccessControl(Store(AccessMode.ASK))
    private val server = HttpServer(0, onWebSocket = { _, ws -> CastReceiver(access) { null }.serve(ws) }) { HttpResponse.text(200, "ok") }

    @After fun tearDown() = server.close()

    private fun connect(path: String, vararg headers: String): Socket = Socket("127.0.0.1", server.port).apply {
        soTimeout = 5000
        getOutputStream().write(("GET $path HTTP/1.1\r\nHost: 127.0.0.1\r\n" + headers.joinToString("") { "$it\r\n" } + "\r\n").toByteArray())
    }

    private fun Socket.status() = getInputStream().bufferedReader().readLine()

    @Test fun `a stranger cannot make us hold a large message`() {
        val s = connect("/cast", "Upgrade: websocket", "Connection: Upgrade", "Sec-WebSocket-Key: AAAAAAAAAAAAAAAAAAAAAA==")
        assertTrue(HttpServer.readHead(s.getInputStream())!!.contains("101"))
        // Claims a 15 MB message. It must be refused before any of it arrives.
        s.getOutputStream().write(byteArrayOf(0x82.toByte(), 0xFF.toByte(), 0, 0, 0, 0, 0, 0xF0.toByte(), 0, 0, 1, 2, 3, 4))
        assertEquals(-1, s.getInputStream().read())
    }

    @Test fun `oversized bodies and other sites are refused`() {
        Socket("127.0.0.1", server.port).use { s ->
            s.soTimeout = 5000
            s.getOutputStream().write("POST / HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: 50000000\r\n\r\n".toByteArray())
            assertNull(s.status())
        }
        val evil = connect("/cast", "Upgrade: websocket", "Connection: Upgrade", "Sec-WebSocket-Key: AAAAAAAAAAAAAAAAAAAAAA==", "Origin: https://evil.example")
        assertTrue(evil.status().contains("403"))
    }

    @Test fun `one device cannot take every connection`() {
        val sockets = List(HttpServer.MAX_PER_CLIENT + 4) { Socket("127.0.0.1", server.port).apply { soTimeout = 3000 } }
        val refused = sockets.takeLast(4).count { try { it.getInputStream().read() == -1 } catch (e: IOException) { e !is java.net.SocketTimeoutException } }
        assertEquals(4, refused)
        sockets.forEach { it.close() }
    }

    @Test fun `a refusal covers new ids from the same address`() {
        var questions = 0
        access.onAsk = { if (it != null) { questions++; it.answer(false) } }
        repeat(5) { assertFalse(access.ask("made-up-id-$it", "Phone", "AirCast", 1000, source = "10.0.0.9")) }
        assertEquals(1, questions)
        assertFalse(access.ask("another", "Phone", "AirCast", 1000, source = "10.0.0.10"))
        assertEquals(2, questions)
    }

    @Test fun `guests are not remembered for good`() {
        access.onAsk = { it?.answer(true) }
        assertTrue(access.ask("ip:10.0.0.9", "DLNA app", "DLNA", 1000, guest = true))
        assertTrue(access.isKnown("ip:10.0.0.9"))
        assertTrue(access.devices().isEmpty())
        access.forgetAll()
        assertFalse(access.isKnown("ip:10.0.0.9"))
    }

    @Test fun `a question can be cancelled without counting as a refusal`() {
        val asked = CompletableFuture<Unit>()
        access.onAsk = { if (it != null) asked.complete(Unit) }
        val answer = CompletableFuture<Boolean>()
        thread { answer.complete(access.ask("phone", "Phone", "AirPlay", 30_000)) }
        asked.get(3, SECONDS); access.cancel()
        assertFalse(answer.get(3, SECONDS))
        access.onAsk = { it?.answer(true) }
        assertTrue(access.ask("phone", "Phone", "AirPlay", 1000))
    }

    @Test fun `names cannot hide tricks`() {
        assertEquals("Mom's iPhone", AccessControl.cleanName("Mom's\u202E iPh\u200Bone\n"))
        assertEquals("Unknown device", AccessControl.cleanName("\u200B\u0000"))
        assertEquals(60, AccessControl.cleanName("x".repeat(500)).length)
    }

    @Test fun `numbers stay plain in every language`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertTrue(access.showPin().all { it in '0'..'9' })
            assertEquals("1:02:03", formatTime(3_723_000))
        } finally { Locale.setDefault(before) }
    }

    @Test fun `subnets are compared bit by bit`() {
        fun a(vararg b: Int) = ByteArray(4) { b[it].toByte() }
        assertTrue(Ssdp.sameSubnet(a(100, 64, 1, 5), a(100, 64, 1, 200), 24))
        assertFalse(Ssdp.sameSubnet(a(100, 64, 1, 5), a(100, 64, 2, 5), 24))
        assertTrue(Ssdp.sameSubnet(a(100, 64, 1, 5), a(100, 64, 0, 5), 23))
        assertFalse(Ssdp.sameSubnet(a(100, 64, 1, 5), a(8, 8, 8, 8), 0))
    }

    @Test fun `old TLS versions are off`() {
        val identity = TlsIdentity.create("test")
        HttpServer(0, identity.serverContext()) { HttpResponse.text(200, "ok") }.use { tls ->
            val s = TlsIdentity.pinnedContext(identity.fingerprint) {}.socketFactory.createSocket("127.0.0.1", tls.port) as javax.net.ssl.SSLSocket
            s.enabledProtocols = arrayOf("TLSv1.2"); s.startHandshake()
            assertEquals("TLSv1.2", s.session.protocol)
            assertArrayEquals(arrayOf("TLSv1.2", "TLSv1.3"), TlsIdentity.modern(arrayOf("SSLv3", "TLSv1", "TLSv1.1", "TLSv1.2", "TLSv1.3")))
        }
    }

    @Test fun `a taken port moves the server to the next one, the same at every start`() {
        java.net.ServerSocket(0).use { other ->
            val taken = other.localPort
            repeat(2) { HttpServer(taken) { HttpResponse.text(200, "ok") }.use { s -> assertTrue("$taken, ${s.port}", s.port in taken + 1..taken + 4) } }
        }
    }
}
