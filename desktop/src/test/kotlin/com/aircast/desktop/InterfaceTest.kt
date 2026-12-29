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
    private val ui by lazy {
        Interface(settings, receiver, object : Actions { override fun toggleFullScreen() {}; override fun openLink(url: String) {}; override fun restartReceivers() { restarts++ } })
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

    @Test fun `keys reach every setting`() {
        ui.page = Interface.Page.SETTINGS
        paint("settings")
        repeat(3 + 2) { ui.move(1) } // past the menu, to New devices
        assertEquals(AccessMode.ASK, settings.mode)
        ui.press(); paint("settings-focus")
        assertEquals(AccessMode.PIN, settings.mode)
        ui.press()
        assertEquals(AccessMode.OPEN, settings.mode)
        assertEquals(2, restarts)
        assertEquals("kept for the next start", AccessMode.OPEN, Settings(folder.root).mode)
    }

    @Test fun `the name can be typed`() {
        ui.page = Interface.Page.SETTINGS
        paint("settings")
        repeat(4) { ui.move(1) }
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
}
