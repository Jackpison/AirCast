package com.aircast.desktop

import com.aircast.core.AccessControl
import com.aircast.core.AccessMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit.SECONDS
import javax.imageio.ImageIO

class InterfaceTest {
    @get:Rule val folder = TemporaryFolder()
    private val settings by lazy { Settings(folder.root).apply { name = "Living room PC" } }
    private val receiver by lazy { Receiver(settings) {} }
    private var restarts = 0
    private var updates = 0
    private var copied = ""
    private val ui by lazy {
        Interface(settings, receiver, object : Actions { override fun toggleFullScreen() {}; override fun openLink(url: String) {}; override fun copy(text: String) { copied = text }; override fun restartReceivers() { restarts++ }; override fun update() { updates++ } })
    }

    private fun paint(name: String, width: Int = 1590, height: Int = 915): BufferedImage {
        val i = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE)
        ui.paint(i)
        System.getProperty("screenshots").takeIf { it.isNotEmpty() }?.let { d ->
            val o = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            o.createGraphics().apply { color = Color(0x1a1610); fillRect(0, 0, width, height); drawImage(i, 0, 0, null) }
            ImageIO.write(o, "png", File(d, "desktop-$name.png"))
        }
        return i
    }

    @Test fun `every page is drawn at every size`() {
        for (p in Interface.Page.entries) for ((w, h) in listOf(1590 to 915, 3840 to 2160, 640 to 380, 1000 to 1400)) {
            ui.page = p
            val i = paint("${p.name.lowercase()}-$w", w, h)
            val colors = HashSet<Int>(); for (y in 0 until h step 5) for (x in w / 4 until w step 5) colors += i.getRGB(x, y)
            assertTrue("$p at $w: ${colors.size}", colors.size > 40)
        }
        ui.page = Interface.Page.HOME
        val i = paint("home")
        assertEquals("the light shows through the banner", 0, i.getRGB((ui.banner!!.maxX * ui.points).toInt() - 60, (ui.banner!!.centerY * ui.points).toInt()) ushr 24)
    }

    @Test fun `copies a problem report without names`() {
        ProblemReport.keep("AirCast: Living room PC refused Anna's phone at 192.168.1.45")
        ui.page = Interface.Page.HELP
        paint("help")
        repeat(MENU + 1) { ui.move(1) }
        ui.press()
        assertTrue(copied, "== Receiving" in copied && "(name) refused" in copied && "x.x.x.45" in copied)
        assertFalse(copied, "Living room" in copied || "192.168." in copied)
    }

    @Test fun `a phone can read the code on the Help page`() {
        receiver.webAddress = "192.168.1.20:8080"
        ui.page = Interface.Page.HELP
        for ((w, h) in listOf(1060 to 610, 1590 to 915, 2560 to 1440)) {
            val i = paint("help-code-$w", w, h)
            val light = ByteArray(w * h) { n -> i.getRGB(n % w, n / w).let { c -> ((c shr 16 and 255) + (c shr 8 and 255) + (c and 255)) / 3 }.toByte() }
            assertEquals("$w", "http://192.168.1.20:8080/", com.aircast.core.Qr.read(light, w, h))
        }
    }

    @Test fun `offers an update, and shows how far it is`() {
        ui.update = "9.9.9"; ui.updateStep = "Install and restart"
        paint("update")
        ui.move(-1); ui.press() // the last thing on the home page
        assertEquals(1, updates)
        ui.updateStep = "Downloading, 43%"; paint("update-downloading")
        ui.page = Interface.Page.FEATURES; paint("update-features")
        ui.move(-1); ui.press()
        assertEquals(2, updates)
    }

    @Test fun `keys reach every setting`() {
        ui.page = Interface.Page.SETTINGS
        paint("settings")
        repeat(MENU + 2) { ui.move(1) } // past the menu, to New devices
        assertEquals(AccessMode.ASK, settings.mode)
        ui.press(); paint("settings-focus")
        assertEquals(AccessMode.PIN, settings.mode)
        ui.press()
        assertEquals(AccessMode.OPEN, settings.mode)
        assertEquals(2, restarts)
        assertEquals("kept for the next start", AccessMode.OPEN, Settings(folder.root).mode)
    }

    private fun home(name: String) = File(folder.root, name).apply { mkdirs() }
    private fun <T> withHome(block: () -> T): T {
        val before = System.setProperty("user.home", folder.root.path)
        try { return block() } finally { System.setProperty("user.home", before) }
    }
    private fun until(what: String, test: () -> Boolean) { val end = System.nanoTime() + 5_000_000_000; while (!test()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(10) } }

    @Test fun `long lists scroll with the wheel and the keys`() = withHome {
        repeat(30) { File(home("Videos"), "Film ${it + 10}.mp4").apply { writeText("x"); setLastModified(1_700_000_000_000 - it * 60_000L) } }
        home("Videos/.hidden").resolve("secret.mp4").writeText("x")
        ui.page = Interface.Page.MEDIA
        until("the folder is read") { paint("media"); Library.VIDEOS.files().size == 30 && ui.reached == 30 }
        assertEquals("Film 10", Library.VIDEOS.files().first().nameWithoutExtension)
        ui.wheel(-5); val wheel = paint("media-wheel")
        assertFalse("the list moved", wheel.getRGB(500, 300) == 0)
        repeat(MENU + 3 + 60) { ui.move(1); paint("media-keys") }
        assertEquals("the keys reach the last film", 30, ui.lastShown)
    }

    @Test fun `devices can be forgotten one by one`() {
        settings.save(listOf(com.aircast.core.KnownDevice("airplay:1", "Priya's iPhone"), com.aircast.core.KnownDevice("ip:10.0.0.2", "A DLNA app")))
        ui.page = Interface.Page.DEVICES
        paint("devices")
        repeat(MENU + 1) { ui.move(1) }; ui.press(); paint("devices-one")
        assertEquals(listOf("Priya's iPhone"), Settings(folder.root).load().map { it.name })
        ui.press(); paint("devices-none")
        assertTrue(settings.load().isEmpty())
    }

    @Test fun `features switch in place`() {
        ui.page = Interface.Page.FEATURES
        paint("features")
        repeat(MENU + 5) { ui.move(1) }; ui.press()
        assertTrue(settings.fill)
        repeat(2) { ui.move(1) }; ui.press(); assertEquals(40, settings.delayMs); ui.press(); assertEquals(100, settings.delayMs)
        paint("features-focus")
    }

    @Test fun `the name can be typed`() {
        ui.page = Interface.Page.SETTINGS
        paint("settings")
        repeat(MENU + 1) { ui.move(1) }
        ui.press()
        assertTrue(ui.isEditing)
        repeat(30) { ui.erase() }
        "Büro 📺".codePoints().forEach(ui::type)
        paint("settings-name")
        ui.press()
        assertEquals("Büro 📺", Settings(folder.root).name)
        assertFalse(ui.isEditing)
    }

    @Test fun `a question is answered with the mouse, and escape says no`() {
        val asked = LinkedBlockingQueue<AccessControl.Request>()
        receiver.access.onAsk = { r -> ui.request = r; r?.let(asked::add) }
        for (yes in listOf(true, false)) {
            val answer = CompletableFuture.supplyAsync { receiver.access.ask("id$yes", "Jo's iPhone", "AirPlay", 5_000) }
            assertNotNull(asked.poll(5, SECONDS))
            paint("question")
            if (yes) { ui.pointer((1060 / 2 - 200) * ui.points, (610 / 2 + 57) * ui.points); assertTrue(ui.click()) } else assertTrue(ui.back())
            assertEquals(yes, answer.get(5, SECONDS))
        }
        paint("after")
        assertNull(ui.request)
    }

    private companion object { val MENU = Interface.Page.entries.size }
}
