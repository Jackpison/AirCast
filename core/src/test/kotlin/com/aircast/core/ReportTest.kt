package com.aircast.core

import org.junit.Assert.*
import org.junit.Test

class ReportTest {
    private val names = listOf("Anna", "Anna's iPhone", "Living room")

    @Test fun `takes out what says who and where`() {
        val cases = mapOf(
            "Accepted Anna's iPhone from 192.168.7.45:53112" to "Accepted (name) from x.x.x.45:53112",
            "GET https://cdn.example.com/v.m3u8?token=abc by living ROOM" to "GET (link) by (name)",
            "PIN: 4821 shown" to "PIN: (hidden) shown",
            "password is hunter22" to "password is (hidden)",
            "deviceid 3A:4f:12:aa:0b:9C" to "deviceid (device id)",
            "from fe80::1c2b:3aff:fe11:9%wlan0 now" to "from (address) now",
            "from 2001:db8:1:2:3:4:5:6 now" to "from (address) now",
            "uuid 0f8fad5b-d9cb-469f-a165-70867728950e" to "uuid (id)",
            "session 00112233445566778899aabb" to "session (id)",
            "mail someone.else@example.org" to "mail (mail)",
        )
        cases.forEach { (from, to) -> assertEquals(to, Report.clean(from, names)) }
    }

    @Test fun `keeps what helps`() {
        for (text in listOf("12-29 12:30:14.979 I/AirCast ( 1491): AirPlay started: 7000", "AirCast 0.3.0 on Android 11, SDK 30", "std::string failed", "decoded 1920x1080 at 59.94 fps, 5 GHz, 433 Mbps",
            "c2.amlogic.avc.decoder", "Error 0xffffffed"))
            assertEquals(text, Report.clean(text, names))
        assertEquals("== App\nAirCast 0.3.0\n\n== Log\nnothing", Report.write(listOf(Report.Part("App", listOf("AirCast 0.3.0")), Report.Part("Log", emptyList())), names))
    }

    @Test fun `a link to GitHub stays short, and keeps the last messages whole`() {
        val lines = (1..300).map { "12:00:%02d message %d äöü “quoted” & more".format(it % 60, it) }
        val link = Report.issue(Report.write(listOf(Report.Part("AirCast", listOf("0.4.0")), Report.Part("Messages", lines)), emptyList()), "0.4.0", "Amazon AFTKA")
        assertTrue("${link.length}", link.length in 3000..4000)
        val text = java.net.URLDecoder.decode(link.substringAfter("&report="), "UTF-8")
        assertTrue(text.startsWith("== AirCast\n0.4.0\n\n== Messages\n12:00:")); assertTrue(text.endsWith(lines.last())); assertFalse('\uFFFD' in text)
        // Even without messages to leave out.
        val long = Report.issue("== AirCast\n" + "ä".repeat(5000), "0.4.0", "TV")
        assertTrue(long.length <= 4000); assertFalse(Regex("%[0-9A-F]?$").containsMatchIn(long))
    }
}
