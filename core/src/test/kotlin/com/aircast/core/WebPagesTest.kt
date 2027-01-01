package com.aircast.core

import java.io.File
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class WebPagesTest {
    private val here = InetAddress.getByName("192.168.1.20")
    private fun ask(path: String, query: Map<String, String> = emptyMap(), headers: Map<String, String> = emptyMap()) =
        HttpRequest("GET", path, query, headers, ByteArray(0), here, here)
    private fun welcome(agent: String, host: String) =
        String(WebPages({ "Fire TV" }).plain(ask("/", headers = mapOf("user-agent" to agent, "host" to host)), 8444).body)

    @Test fun `an Android phone is offered the app, at the address it came by`() {
        val page = welcome("Mozilla/5.0 (Linux; Android 15)", "192.168.1.20:8080")
        assertTrue(page, "intent://192.168.1.20:8080/#Intent;scheme=aircast;package=io.github.jackpison.aircast;" in page)
        assertEquals("the page still tells a searching phone where to go", 8444, Finder.read(page, "192.168.1.20", "")?.port)
    }

    @Test fun `nobody else is, and no address from outside gets into the page`() {
        assertFalse("intent:" in welcome("Mozilla/5.0 (iPhone)", "192.168.1.20:8080"))
        assertFalse("{{" in welcome("Mozilla/5.0 (iPhone)", "192.168.1.20:8080"))
        for (host in listOf("evil.example", "1.2.3.4/\"><script>", "")) assertFalse(host, "intent:" in welcome("Android", host))
    }

    @Test fun `the problem report needs the code from the TV`() {
        val files = object : WebPages.Files {
            override fun check(code: String?) = code == "123456"
            override fun recordings() = emptyList<File>()
            override fun saveSubtitle(name: String, data: ByteArray) = null
            override fun report() = WebPages.Problem("== AirCast\nthe <report>\n\n== Messages\nlast words", "0.4.0", "Amazon \"AFTKA\"")
            override fun opensReport(key: String) = key == "k7m4x2qp"
        }
        val web = WebPages({ "Fire TV" }, files)
        assertTrue("the &lt;report&gt;" in String(web.secure(ask("/report", mapOf("code" to "123456"))).body))
        for (q in listOf(emptyMap(), mapOf("code" to "000000"))) assertFalse("the &lt;report" in String(web.secure(ask("/report", q)).body))
        // The code beside the report opens it without a warning, and opens nothing else.
        val page = web.plain(ask("/r/k7m4x2qp"), null)
        val html = String(page.body)
        assertEquals(200, page.status); assertTrue("the &lt;report&gt;" in html); assertFalse("<report>" in html); assertFalse("{{" in html)
        assertTrue(html, "issues/new?template=problem.yml&amp;version=0.4.0&amp;screen=Amazon%20%22AFTKA%22&amp;report=" in html)
        assertEquals("no-store", page.headers["Cache-Control"])
        for (path in listOf("/r/", "/r/wrong", "/report", "/files")) web.plain(ask(path, mapOf("code" to "k7m4x2qp")), 8444).let { assertEquals(path, 404, it.status); assertFalse("report&gt;" in String(it.body)) }
        assertEquals(404, WebPages({ "TV" }).plain(ask("/r/k7m4x2qp"), 8444).status)
        assertFalse("the &lt;report" in String(web.secure(ask("/files", mapOf("code" to "k7m4x2qp"))).body))
        assertTrue("/report?code=123456" in String(web.secure(ask("/files", mapOf("code" to "123456"))).body))
    }
}
