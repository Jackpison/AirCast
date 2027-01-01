package com.aircast.core

import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    private fun json(url: String = "https://github.com/Jackpison/AirCast/releases/download/v0.2.0/AirCast-0.2.0-TV.apk", name: String = "AirCast-0.2.0-TV.apk") =
        """{"tag_name":"v0.2.0","body":"Faster.\n","assets":[{"name":"notes.txt"},{"name":"$name","size":123,"digest":"sha256:ABCD","browser_download_url":"$url"}]}"""

    @Test fun `reads a release`() =
        assertEquals(Release("0.2.0", "https://github.com/Jackpison/AirCast/releases/download/v0.2.0/AirCast-0.2.0-TV.apk", 123, "abcd", "Faster."), Release.parse(json(), listOf("TV-arm.apk", "TV.apk")))

    @Test fun `shows the changes as plain text`() {
        val notes = "## What's new in v0.2.0\r\n\r\n### Fixed\n\n- **Sound** stays in `sync`, see [the guide](https://example.com/a).\n\n\n## Install or update\n\n- Download it"
        assertEquals("Fixed\n\n• Sound stays in sync, see the guide.", Release("0.2.0", "", 0, null, notes).changes)
        assertEquals("Faster.", Release("0.2.0", "", 0, null, "Faster.\n\n---\n\n### Downloads\n\n- A file").changes)
        assertEquals("Faster.", Release.parse(json(), listOf("TV-arm.apk", "TV.apk"))!!.changes)
    }

    @Test fun `ignores anything unexpected`() {
        assertNull(Release.parse(json(url = "http://github.com/x/AirCast-0.2.0-TV.apk"), listOf("TV-arm.apk", "TV.apk")))
        assertNull(Release.parse(json(url = "https://github.com.evil.example/AirCast-0.2.0-TV.apk"), listOf("TV-arm.apk", "TV.apk")))
        assertNull("somebody else's project", Release.parse(json(url = "https://github.com/evil/AirCast/releases/download/v0.2.0/AirCast-0.2.0-TV.apk"), listOf("TV.apk")))
        assertNull(Release.parse(json(name = "Other.apk"), listOf("TV-arm.apk", "TV.apk")))
        assertNull("a file of another version", Release.parse(json(name = "AirCast-0.1.9-TV.apk"), listOf("TV-arm.apk", "TV.apk")))
        assertNull(Release.parse("""{"message":"Not Found"}""", listOf("TV.apk")))
        assertNull(Release.parse("<html>", listOf("TV-arm.apk", "TV.apk")))
    }

    @Test fun `compares versions as numbers`() {
        assertTrue(Release.isNewer("0.10.0", "0.9.9"))
        assertTrue(Release.isNewer("v1.0", "0.9.9"))
        assertFalse(Release.isNewer("0.1.0", "0.1.0"))
        assertFalse(Release.isNewer("0.1", "0.1.0"))
        assertFalse(Release.isNewer("nightly", "0.1.0"))
    }

    @Test fun `the headlines are what a version says in bold`() {
        val notes = "### Added\n\n- **Linux: updates** work\n- **A code to scan.** It opens **more**\n- Plain point\n### Fixed\n- **iPhone: no black screen**, ever"
        assertEquals(listOf("A code to scan", "iPhone: no black screen"), Release.highlights(notes))
    }
}
