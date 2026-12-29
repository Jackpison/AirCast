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

    /** Hands the pictures of the clip, and a tone, to [recorder] as a screen would. */
    private fun share(recorder: Recorder, change: Int) {
        val begin = 5_000_000L
        val pictures = ArrayList<Picture>()
        val file = java.io.File.createTempFile("clip", ".mp4").apply { writeBytes(clip); deleteOnExit() }
        player.open(file)
        until("it plays") { player.state == State.PLAYING }
        until("it ends") { player.next(System.nanoTime() / 1000)?.let { pictures += it }; player.finished }
        pictures.forEachIndexed { i, p ->
            val at = begin + i * 40_000L
            // Halfway, the phone is turned.
            val turned = if (i < change) null else org.bytedeco.ffmpeg.global.avutil.av_frame_alloc().width(p.height).height(p.width).format(0).also { org.bytedeco.ffmpeg.global.avutil.av_frame_get_buffer(it, 0) }
            Picture(turned ?: org.bytedeco.ffmpeg.global.avutil.av_frame_clone(p.frame), at).use(recorder::picture)
            val pcm = java.nio.ByteBuffer.allocate(1764 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (n in 0 until 1764) { val v = (8000 * kotlin.math.sin(2 * Math.PI * 440 * (i * 1764 + n) / 44_100)).toInt().toShort(); pcm.putShort(v); pcm.putShort(v) }
            recorder.sound(pcm.array(), 44_100, 2, at)
            p.close(); Thread.sleep(8)
        }
    }

    @Test fun `a screen is recorded with its sound, also when the phone turns`() {
        val target = java.io.File.createTempFile("recording", ".mp4").apply { delete(); deleteOnExit() }
        val done = java.util.concurrent.CompletableFuture<String>()
        val recorder = Recorder(target) { _, problem -> done.complete(problem ?: "saved") }
        share(recorder, 25)
        recorder.stop()
        assertEquals("saved", done.get(20, java.util.concurrent.TimeUnit.SECONDS))
        System.getProperty("screenshots").takeIf { it.isNotEmpty() }?.let { target.copyTo(java.io.File(it, "recording.mp4"), overwrite = true) }
        player.open(target)
        until("the recording plays") { player.state == State.PLAYING }
        assertTrue("it lasts ${player.durationMs} ms", player.durationMs in 1500..2300)
        var shown = 0
        until("it ends") { player.next(System.nanoTime() / 1000)?.use { assertEquals(160, it.width); shown++ }; player.finished }
        assertTrue("$shown pictures", shown >= 30)
    }

    @Test fun `a recording without a picture leaves nothing behind`() {
        val target = java.io.File.createTempFile("recording", ".mp4").apply { delete() }
        val done = java.util.concurrent.CompletableFuture<String?>()
        Recorder(target) { _, problem -> done.complete(problem) }.stop()
        assertEquals("There was no picture to record", done.get(5, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(!target.exists() && !java.io.File(target.path + ".part").exists())
    }

    @Test fun `a browser without H264 is shown too`() {
        val data = javaClass.getResourceAsStream("/frame.vp8")!!.readBytes()
        var size = ""
        VideoDecoder.live("vp8").use { it.decode(data, 7) { p -> size = "${p.width}x${p.height} at ${p.showAtUs}"; p.close() } }
        assertEquals("160x90 at 7", size)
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
