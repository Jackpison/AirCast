package com.aircast.app

import com.aircast.core.AccessControl
import com.aircast.core.AccessMode
import com.aircast.core.Cast
import com.aircast.core.CastReceiver
import com.aircast.core.HttpResponse
import com.aircast.core.HttpServer
import com.aircast.core.KnownDevice
import java.net.Socket
import java.util.Collections
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Whoever is on the Wi-Fi can send these, before the TV has asked about them. They must not end the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HostileTest {
    @Test fun `a message nested without end only ends itself`() {
        val crashes = Collections.synchronizedList(ArrayList<Throwable>())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e } // on a device, this would be the end of the app
        val access = AccessControl(object : AccessControl.Store {
            override val mode = AccessMode.ASK
            override fun load() = emptyList<KnownDevice>()
            override fun save(devices: List<KnownDevice>) {}
        })
        val receiver = CastReceiver(access) { null }
        try {
            HttpServer(0, onWebSocket = { _, ws -> receiver.serve(ws) }) { HttpResponse.text(200, "fine") }.use { server ->
                for (nested in listOf("[".repeat(16_000), "{\"a\":".repeat(3_200))) Socket("127.0.0.1", server.port).use { s ->
                    s.soTimeout = 10_000
                    val out = s.getOutputStream()
                    out.write("GET ${Cast.PATH} HTTP/1.1\r\nHost: 127.0.0.1\r\nUpgrade: websocket\r\nSec-WebSocket-Key: x\r\n\r\n".toByteArray())
                    val n = nested.length
                    out.write(byteArrayOf(0x81.toByte(), 0xFE.toByte(), (n shr 8).toByte(), n.toByte(), 0, 0, 0, 0)) // a mask of zeros changes nothing
                    out.write(nested.toByteArray())
                    out.flush()
                    runCatching { s.getInputStream().readBytes() } // until the TV hangs up
                }
                Thread.sleep(300)
                assertEquals("fine", Socket("127.0.0.1", server.port).use { s ->
                    s.getOutputStream().write("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n".toByteArray())
                    String(s.getInputStream().readBytes()).substringAfter("\r\n\r\n")
                })
            }
            assertEquals(emptyList<String>(), crashes.map { it.javaClass.name })
        } finally { Thread.setDefaultUncaughtExceptionHandler(before) }
    }
}
