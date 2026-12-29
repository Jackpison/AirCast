package com.aircast.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

class DlnaTest {
    private class FakePlayer : MediaControl {
        override var state = MediaControl.State.EMPTY
        override var positionMs = 0L
        override var durationMs = 0L
        override var volume = 50
        override var muted = false
        val loaded = ArrayList<MediaItemInfo>()
        override fun load(item: MediaItemInfo) { loaded += item; state = MediaControl.State.PLAYING; durationMs = 90_000 }
        override fun play() { state = MediaControl.State.PLAYING }
        override fun pause() { state = MediaControl.State.PAUSED }
        override fun stop() { state = MediaControl.State.STOPPED }
        override fun seekTo(ms: Long) { positionMs = ms }
    }

    private val player = FakePlayer()
    private var allowed = true
    private var approved = false
    private var questions = 0
    private val renderer = DlnaRenderer("Living <room>", "1234", player) { _, ask -> if (ask) { questions++; approved = allowed }; approved }
    private val server = HttpServer(0) { renderer.handle(it) ?: HttpResponse.text(404, "no") }
    private val base = "http://127.0.0.1:${server.port}"

    @After fun tearDown() { renderer.close(); server.close() }

    private fun call(service: String, action: String, vararg args: Pair<String, String>): Pair<Int, Map<String, String>> {
        val c = URL("$base/dlna/$service/control").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        val body = args.joinToString("") { (k, v) -> "<$k>${Xml.escape(v)}</$k>" }
        c.outputStream.write(("<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>" +
            "<u:$action xmlns:u=\"urn:schemas-upnp-org:service:$service:1\"><InstanceID>0</InstanceID>$body</u:$action></s:Body></s:Envelope>").toByteArray())
        val stream = if (c.responseCode == 200) c.inputStream else c.errorStream
        val root = Xml.parse(String(stream.readBytes()))
        return c.responseCode to (root.find("Body")!!.children().first().children().associate { it.simpleName to it.textContent })
    }

    private val meta = """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="1" parentID="0"><dc:title>Trip &amp; beach</dc:title><upnp:class>object.item.videoItem</upnp:class><res duration="0:01:30.500" protocolInfo="http-get:*:video/mp4:*">http://10.0.0.2/a</res></item></DIDL-Lite>"""

    @Test fun `plays, pauses, seeks and reports back`() {
        assertEquals("NO_MEDIA_PRESENT", call("AVTransport", "GetTransportInfo").second["CurrentTransportState"])
        assertEquals(500, call("AVTransport", "Play", "Speed" to "1").first)
        assertEquals(200, call("AVTransport", "SetAVTransportURI", "CurrentURI" to "http://10.0.0.2/a", "CurrentURIMetaData" to meta).first)
        assertTrue(player.loaded.isEmpty())
        call("AVTransport", "Play", "Speed" to "1")
        assertEquals(MediaItemInfo("http://10.0.0.2/a", "Trip & beach", MediaKind.VIDEO, "video/mp4", durationMs = 90_500), player.loaded.single())
        call("AVTransport", "Pause")
        assertEquals("PAUSED_PLAYBACK", call("AVTransport", "GetTransportInfo").second["CurrentTransportState"])
        call("AVTransport", "Play", "Speed" to "1")
        assertEquals("resuming must not reload", 1, player.loaded.size)
        call("AVTransport", "Seek", "Unit" to "REL_TIME", "Target" to "00:01:05")
        val pos = call("AVTransport", "GetPositionInfo").second
        assertEquals("0:01:05", pos["RelTime"]); assertEquals("0:01:30", pos["TrackDuration"]); assertEquals(meta, pos["TrackMetaData"])
        call("AVTransport", "SetNextAVTransportURI", "NextURI" to "http://10.0.0.2/b.jpg", "NextURIMetaData" to "")
        assertTrue(renderer.playNext())
        assertEquals(MediaKind.IMAGE, player.loaded.last().kind)
        assertFalse(renderer.playNext())
        call("RenderingControl", "SetVolume", "Channel" to "Master", "DesiredVolume" to "130")
        assertEquals("100", call("RenderingControl", "GetVolume", "Channel" to "Master").second["CurrentVolume"])
    }

    @Test fun `refusals and bad input`() {
        allowed = false
        assertEquals(500, call("AVTransport", "SetAVTransportURI", "CurrentURI" to "http://x/a", "CurrentURIMetaData" to "").first)
        allowed = true
        assertEquals(500, call("AVTransport", "SetAVTransportURI", "CurrentURI" to "file:///data/secret", "CurrentURIMetaData" to "").first)
        assertEquals(500, call("AVTransport", "Explode").first)
        assertThrows(java.io.IOException::class.java) { Xml.parse("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><a>&x;</a>") }
    }

    @Test fun `describes itself with valid XML`() {
        val d = Xml.parse(URL("$base/dlna/device.xml").readText())
        assertEquals("Living <room>", d.find("friendlyName")!!.textContent)
        for (s in d.findAll("service")) {
            val scpd = Xml.parse(URL(base + s.find("SCPDURL")!!.textContent).readText())
            val variables = scpd.findAll("stateVariable").map { it.find("name")!!.textContent }.toSet()
            scpd.findAll("relatedStateVariable").forEach { assertTrue(it.textContent in variables) }
        }
    }

    @Test fun `sends events to subscribers, and only to the one who asked`() {
        fun subscribe(callback: String) = Socket("127.0.0.1", server.port).use {
            it.getOutputStream().write("SUBSCRIBE /dlna/AVTransport/event HTTP/1.1\r\nHost: 127.0.0.1\r\nCALLBACK: <$callback>\r\nNT: upnp:event\r\nConnection: close\r\n\r\n".toByteArray())
            String(it.getInputStream().readBytes())
        }
        assertTrue(subscribe("http://192.0.2.1/x").contains(" 412 "))
        ServerSocket(0).use { callback ->
            callback.soTimeout = 4000
            assertTrue(subscribe("http://127.0.0.1:${callback.localPort}/ev").contains("SID: uuid:"))
            val text = callback.accept().use { s -> HttpServer.readHead(s.getInputStream())!!.also { s.getOutputStream().write("HTTP/1.1 200 OK\r\n\r\n".toByteArray()) } }
            assertTrue(text.startsWith("NOTIFY /ev") && text.contains("SEQ: 0"))
        }
    }

    @Test fun `reads a media server's folders`() {
        val didl = """<DIDL-Lite xmlns:dc="d" xmlns:upnp="u"><container id="64" childCount="3"><dc:title>Movies</dc:title></container>
            <item id="9"><dc:title>Song</dc:title><upnp:class>object.item.audioItem.musicTrack</upnp:class><upnp:artist>Band</upnp:artist>
            <res protocolInfo="http-get:*:audio/flac:*" duration="0:03:00">http://nas/s.flac</res></item></DIDL-Lite>"""
        HttpServer(0) { r ->
            if (r.method == "GET") HttpResponse(200, "text/xml", """<root><device><friendlyName>NAS</friendlyName><UDN>uuid:n</UDN><serviceList><service>
                <serviceType>urn:schemas-upnp-org:service:ContentDirectory:1</serviceType><controlURL>/cd</controlURL></service></serviceList></device></root>""".toByteArray())
            else HttpResponse(200, "text/xml", "<e><Body><BrowseResponse><Result>${Xml.escape(didl)}</Result><TotalMatches>2</TotalMatches></BrowseResponse></Body></e>".toByteArray())
        }.use { s ->
            val nas = DlnaServer.connect(URL("http://127.0.0.1:${s.port}/d.xml"))!!
            assertEquals("NAS", nas.name)
            val (folder, item) = nas.browse()
            assertEquals(DlnaServer.Folder("64", "Movies", 3), folder)
            assertEquals(MediaItemInfo("http://nas/s.flac", "Song", MediaKind.AUDIO, "audio/flac", "Band", null, 180_000), (item as DlnaServer.Item).media)
        }
    }

    @Test fun `is found by a search on the network`() {
        val local = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.supportsMulticast() && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address }
        org.junit.Assume.assumeNotNull(local)
        val target = SsdpResponder.Target("http://${local!!.hostAddress}:1/x", mapOf("X-AirCast-Name" to "TV"))
        SsdpResponder(local as InetAddress, "abcd", mapOf(Ssdp.AIRCAST_TYPE to target)).use {
            val found = CopyOnWriteArrayList<Ssdp.Found>()
            Ssdp.search(Ssdp.AIRCAST_TYPE, local, 2) { found += it }
            assertEquals(1, found.size)
            assertEquals("TV", found[0].headers["x-aircast-name"])
        }
    }

    /** What Android does to an app's sockets when it sees fit. */
    private fun cut(owner: Any, field: String) = owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.let { (it.get(owner) as java.io.Closeable).close() }

    @Test fun `is found again after its sockets were cut`() {
        val local = java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.supportsMulticast() && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address }
        org.junit.Assume.assumeNotNull(local)
        HttpServer(0, name = "test") { HttpResponse.text(200, "here") }.use { web ->
            SsdpResponder(local as InetAddress, "abcd", mapOf(Ssdp.AIRCAST_TYPE to SsdpResponder.Target("http://${local.hostAddress}:1/x"))).use { ssdp ->
                Thread.sleep(300)
                cut(web, "server"); cut(ssdp, "socket")
                Thread.sleep(1600)
                Socket("127.0.0.1", web.port).use { s ->
                    s.getOutputStream().write("GET / HTTP/1.1\r\nHost: 127.0.0.1\r\nConnection: close\r\n\r\n".toByteArray())
                    assertTrue(s.getInputStream().reader().readText().endsWith("here"))
                }
                val found = CopyOnWriteArrayList<Ssdp.Found>()
                Ssdp.search(Ssdp.AIRCAST_TYPE, local, 2) { found += it }
                assertEquals(1, found.size)
            }
        }
    }

    @Test fun `a device that was not approved changes nothing`() {
        allowed = false
        for ((service, action) in listOf("AVTransport" to "Play", "AVTransport" to "Pause", "AVTransport" to "Stop", "AVTransport" to "Next",
            "RenderingControl" to "SetVolume", "RenderingControl" to "SetMute")) assertEquals(action, 500, call(service, action, "DesiredVolume" to "100", "DesiredMute" to "1").first)
        assertEquals("only choosing media asks", 0, questions)
        assertEquals(500, call("AVTransport", "SetNextAVTransportURI", "NextURI" to "http://10.0.0.2/b").first)
        assertEquals(500, call("AVTransport", "Next").first)
        assertTrue(player.loaded.isEmpty())
        assertEquals(50, player.volume); assertFalse(player.muted)
        assertEquals("looking is fine", 200, call("AVTransport", "GetTransportInfo").first)
    }

    @Test fun `web pages and local files are refused`() {
        Socket("127.0.0.1", server.port).use { s ->
            val body = "<s:Envelope xmlns:s=\"x\"><s:Body><u:Stop xmlns:u=\"y\"/></s:Body></s:Envelope>"
            s.getOutputStream().write(("POST /dlna/AVTransport/control HTTP/1.1\r\nHost: 127.0.0.1:${server.port}\r\nOrigin: http://evil.example\r\n" +
                "Content-Type: text/plain\r\nContent-Length: ${body.length}\r\n\r\n$body").toByteArray())
            assertTrue(s.getInputStream().bufferedReader().readLine().contains("403"))
        }
        for (uri in listOf("file:///data/data/com.aircast.app/files/airplay.pem", "content://settings/secure", "javascript:1"))
            assertEquals(uri, 500, call("AVTransport", "SetAVTransportURI", "CurrentURI" to uri).first)
        val didl = """<DIDL-Lite><item id="1"><title>x</title><res protocolInfo="http-get:*:video/mp4:*">file:///etc/hosts</res></item></DIDL-Lite>"""
        assertTrue(DlnaServer.parseEntries(didl).isEmpty())
    }
}
