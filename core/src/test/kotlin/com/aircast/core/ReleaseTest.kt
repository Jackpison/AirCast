package com.aircast.core

import org.junit.Assert.*
import org.junit.Test

class ReleaseTest {
    private fun json(url: String = "https://github.com/Jackpison/AirCast/releases/download/v0.2.0/AirCast.apk", name: String = "AirCast.apk") =
        """{"tag_name":"v0.2.0","body":"Faster.\n","assets":[{"name":"notes.txt"},{"name":"$name","size":123,"digest":"sha256:ABCD","browser_download_url":"$url"}]}"""

    @Test fun `reads a release`() =
        assertEquals(Release("0.2.0", "https://github.com/Jackpison/AirCast/releases/download/v0.2.0/AirCast.apk", 123, "abcd", "Faster."), Release.parse(json()))

    @Test fun `shows the changes as plain text`() {
        val notes = "## What's new in v0.2.0\r\n\r\n### Fixed\n\n- **Sound** stays in `sync`, see [the guide](https://example.com/a).\n\n\n## Install or update\n\n- Download it"
        assertEquals("Fixed\n\n• Sound stays in sync, see the guide.", Release("0.2.0", "", 0, null, notes).changes)
        assertEquals("Faster.", Release.parse(json())!!.changes)
    }

    @Test fun `ignores anything unexpected`() {
        assertNull(Release.parse(json(url = "http://github.com/x/AirCast.apk")))
        assertNull(Release.parse(json(url = "https://github.com.evil.example/AirCast.apk")))
        assertNull(Release.parse(json(name = "Other.apk")))
        assertNull(Release.parse("""{"message":"Not Found"}"""))
        assertNull(Release.parse("<html>"))
    }

    @Test fun `compares versions as numbers`() {
        assertTrue(Release.isNewer("0.10.0", "0.9.9"))
        assertTrue(Release.isNewer("v1.0", "0.9.9"))
        assertFalse(Release.isNewer("0.1.0", "0.1.0"))
        assertFalse(Release.isNewer("0.1", "0.1.0"))
        assertFalse(Release.isNewer("nightly", "0.1.0"))
    }
}
