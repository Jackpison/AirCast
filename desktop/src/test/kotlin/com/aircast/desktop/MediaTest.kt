package com.aircast.desktop

import com.aircast.core.HttpResponse
import com.aircast.core.HttpServer
import com.aircast.core.MediaControl.State
import com.aircast.core.MediaItemInfo
import com.aircast.core.MediaKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class MediaTest {
    private val clip = javaClass.getResourceAsStream("/clip.mp4")!!.readBytes()
    private val photo = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(5000, 100, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
    private val server = HttpServer(0) { r ->
        when (r.path) { "/clip.mp4" -> HttpResponse(200, "video/mp4", clip); "/photo.png" -> HttpResponse(200, "image/png", photo); else -> HttpResponse.text(404, "Not here") }
    }
    private val player = MediaPlayer {}
    private fun link(name: String) = "http://127.0.0.1:${server.port}/$name"

    @After fun close() { player.stop(); server.close() }

    private fun until(what: String, seconds: Int = 10, test: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (!test()) { assertTrue("waiting until $what (${player.state}, ${player.error})", System.nanoTime() < end); Thread.sleep(5) }
    }

    @Test fun `a video plays to its end, with its pictures on time`() {
        player.load(MediaItemInfo(link("clip.mp4"), title = "Clip"))
        var shown = 0
        until("it plays") { player.state == State.PLAYING }
        assertEquals(2000.0, player.durationMs.toDouble(), 100.0)
        until("it ends") { player.next(System.nanoTime() / 1000)?.use { assertEquals(160, it.width); shown++ }; player.finished }
        assertTrue("$shown of 50 pictures", shown >= 40)
        assertNull(player.error)
    }

    @Test fun `it pauses, goes on and jumps`() {
        player.load(MediaItemInfo(link("clip.mp4")))
        until("it plays") { player.state == State.PLAYING && player.positionMs > 300 }
        player.pause()
        val at = player.positionMs
        Thread.sleep(200)
        assertEquals(at, player.positionMs)
        player.seekTo(1500)
        until("it plays on") { player.state == State.PLAYING }
        assertTrue("position ${player.positionMs}", player.positionMs in 1300..1900)
    }

    @Test fun `a wide photo is made to fit, and a missing file says so`() {
        player.load(MediaItemInfo(link("photo.png"), kind = MediaKind.IMAGE))
        until("it shows") { player.photo != null }
        assertEquals(2500, player.photo!!.width)
        player.load(MediaItemInfo(link("missing.mp4")))
        until("it gives up") { player.error != null }
        assertEquals(State.EMPTY, player.state)
    }

    @Test fun `files on this computer stay out of reach`() {
        val file = java.io.File.createTempFile("clip", ".mp4").apply { writeBytes(clip); deleteOnExit() }
        player.load(MediaItemInfo(file.toURI().toString()))
        assertNull(player.item)
    }

    @Test fun `sound of an iPhone is decoded`() {
        AacDecoder(lowDelay = true).use { d ->
            // The packet iPhones send while nothing plays.
            val silence = d.decode(byteArrayOf(0x00, 0x68, 0x34, 0x00))
            if (silence != null) assertEquals(480 * 4, silence.size)
        }
        assertNotNull(VideoDecoder.live("h265").also { it.close() })
    }
}
