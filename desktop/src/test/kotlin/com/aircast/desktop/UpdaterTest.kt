package com.aircast.desktop

import com.aircast.core.Release
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The parts that need no Windows. desktop/windows/make-setup.ps1 tries real updates there. */
class UpdaterTest {
    @get:Rule val folder = TemporaryFolder()

    private val data = ByteArray(300_000) { (it * 7).toByte() }
    private fun release(sha: String?) = Release("9.9.9", "", data.size.toLong(), sha, "")
    private val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    @Test fun `keeps only a download that matches its checksum`() {
        val f = File(folder.root, "setup.exe")
        val seen = ArrayList<Int>()
        Updater.fetch(data.inputStream(), f, release(sha)) { seen += it }
        assertTrue(data.contentEquals(f.readBytes()))
        assertEquals(100, seen.last())
        for (bad in listOf(sha.reversed(), null)) {
            assertThrows(Updater.Refused::class.java) { Updater.fetch(data.inputStream(), f, release(bad)) {} }
            assertFalse("a file that may not run must not stay", f.exists())
        }
        assertThrows("cut short", Updater.Refused::class.java) { Updater.fetch(data.copyOf(1000).inputStream(), f, release(sha)) {} }
    }

    private fun zip(vararg names: String) = File(folder.root, "p.zip").also { f ->
        ZipOutputStream(f.outputStream()).use { z -> names.forEach { z.putNextEntry(ZipEntry(it)); if (!it.endsWith("/")) z.write(it.toByteArray()); z.closeEntry() } }
    }

    private val whole = arrayOf("AirCast/", "AirCast/AirCast.exe", "AirCast/app/a.jar", "AirCast/runtime/bin/java.dll")

    @Test fun `unpacks the program and leaves the settings alone`() {
        val to = File(folder.root, "new")
        Updater.unpack(zip(*whole, "AirCast/Data/", "AirCast/Data/About this folder.txt"), to)
        assertEquals(setOf("AirCast.exe", "app", "runtime"), to.list()!!.toSet())
        assertEquals("AirCast/app/a.jar", File(to, "app/a.jar").readText())
        // As Windows' own PowerShell writes them.
        val other = File(folder.root, "other")
        Updater.unpack(zip("AirCast\\AirCast.exe", "AirCast\\app\\a.jar", "AirCast\\runtime\\x", "AirCast\\Data\\settings.json"), other)
        assertEquals(setOf("AirCast.exe", "app", "runtime"), other.list()!!.toSet())
    }

    @Test fun `refuses anything else`() {
        val to = File(folder.root, "new")
        assertThrows(Updater.Refused::class.java) { Updater.unpack(zip("AirCast/AirCast.exe", "AirCast/app/a.jar"), to) }
        assertThrows("out of its folder", Updater.Refused::class.java) { Updater.unpack(zip(*whole, "AirCast/../../evil.txt"), to) }
        assertFalse(File(folder.root.parentFile, "evil.txt").exists() || File(folder.root, "evil.txt").exists())
    }
}
