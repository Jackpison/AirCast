package com.aircast.core

import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList

class FinderTest {
    private val here = InetAddress.getByName("127.0.0.1")

    private fun look(port: Int): List<Finder.Receiver> {
        val found = CopyOnWriteArrayList<Finder.Receiver>()
        // 127.0.0.2 to 9 are this machine too; the server says which of them was asked.
        Finder.look((1..9).map { InetAddress.getByName("127.0.0.$it") }, port) { found += it }
        return found.sortedBy { it.host }
    }

    @Test fun `finds a TV by its web page alone`() {
        val web = WebPages({ "Bed & <Bath>" }, id = "abc")
        HttpServer(0, name = "test") { web.plain(it, 8444) }.use { s ->
            val found = look(s.port)
            assertEquals(Finder.Receiver("abc", "Bed & <Bath>", "127.0.0.1", 8444), found.first())
            assertEquals(9, found.size)
        }
    }

    @Test fun `finds a TV that runs 0_2_0, which does not say its id`() {
        val web = WebPages({ "Fire TV" })
        HttpServer(0, name = "test") { web.plain(it, 8445) }.use { s -> assertEquals(Finder.Receiver("", "Fire TV", "127.0.0.1", 8445), look(s.port).first()) }
    }

    @Test fun `leaves everything else alone`() {
        HttpServer(0, name = "test") { HttpResponse.text(200, "a printer") }.use { assertTrue(look(it.port).isEmpty()) }
        val web = WebPages({ "TV" })
        HttpServer(0, name = "test") { web.plain(it, null) }.use { assertTrue("sharing is off", look(it.port).isEmpty()) }
        val elsewhere = String(web.plain(HttpRequest("GET", "/", emptyMap(), emptyMap(), ByteArray(0), here, here), 1).body)
        assertNull("a link to another device", Finder.read(elsewhere, "10.0.0.9", ""))
    }

    @Test fun `looks at the home network and not at itself`() {
        val n = Finder.neighbours(InetAddress.getByName("192.168.1.20")).map { it.hostAddress }
        assertEquals(253, n.size)
        assertTrue("192.168.1.1" in n && "192.168.1.254" in n && "192.168.1.20" !in n)
    }

    @Test fun `finds a TV at a typed address, on any port it may have taken`() {
        val web = WebPages({ "Fire TV" }, id = "abc")
        HttpServer(0, name = "test") { web.plain(it, 8444) }.use { s ->
            assertEquals("Fire TV", Finder.at("127.0.0.1", s.port)?.name)
        }
        assertNull(Finder.at("127.0.0.1", 1))
    }

    @Test fun `tells devices that are there from addresses that are empty`() {
        val alive = CopyOnWriteArrayList<String>()
        Finder.look(listOf(InetAddress.getByName("127.0.0.3")), 1, { alive += it.hostAddress }) {}
        assertEquals(listOf("127.0.0.3"), alive) // it refuses, so it is there
        assertEquals(Finder.Missing.NOT_OPEN, Finder.missing("127.0.0.3"))
    }

    @Test fun `does not give up on an address at the first silence`() {
        val tv = Finder.Receiver("a", "Den", "192.168.1.45", 8444); val moved = tv.copy(host = "192.168.1.46")
        var calls = 0; var searches = 0
        fun locate(answersAt: Int, missing: Finder.Missing = Finder.Missing.UNREACHABLE, others: List<Finder.Receiver> = emptyList(), alive: Int = 1): Finder.Place {
            calls = 0; searches = 0
            return Finder.locate(tv.host, { if (++calls >= answersAt) tv else null }, { missing }) { found -> searches++; others.forEach(found); alive }
        }
        assertEquals(Finder.Here(tv), locate(1)); assertEquals("no search needed", 0, searches)
        assertEquals("the second call wakes it", Finder.Here(tv), locate(2)); assertEquals(1, searches)
        assertEquals("the search met it", Finder.Here(tv), locate(9, others = listOf(moved, tv)))
        assertEquals(Finder.Elsewhere(listOf(moved)), locate(9, others = listOf(moved)))
        assertEquals(Finder.NotOpen, locate(9, Finder.Missing.NOT_OPEN)); assertEquals(0, searches)
        assertEquals(Finder.Silent(false), locate(9)); assertEquals(Finder.Silent(true), locate(9, alive = 4))
    }

    @Test fun `hears who answers a question for AirPlay`() {
        java.net.DatagramSocket(0, here).use { tv ->
            Thread {
                val p = java.net.DatagramPacket(ByteArray(500), 500)
                tv.receive(p)
                val asked = p.data.copyOf(p.length)
                asked[2] = 0x84.toByte() // the same words, as an answer
                tv.send(java.net.DatagramPacket(asked, asked.size, p.socketAddress))
            }.apply { isDaemon = true }.start()
            val heard = CopyOnWriteArrayList<InetAddress>()
            Finder.airPlay(null, 1, 0, here, tv.localPort) { heard += it }
            assertEquals(listOf(here), heard)
        }
    }
}
