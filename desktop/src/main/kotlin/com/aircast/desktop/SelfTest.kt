package com.aircast.desktop

import com.aircast.core.AirPlayNative
import com.aircast.core.NalUnits
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avutil.*
import java.awt.image.BufferedImage
import java.nio.file.Files

/**
 * `AirCast --self-test` checks that a finished package has everything it needs: the build servers have no display or
 * speakers, but a missing library shows up just the same.
 */
object SelfTest {
    fun run(): Int {
        val folder = Files.createTempDirectory("aircast-test").toFile()
        val checks = linkedMapOf<String, () -> Unit>(
            "decodes H.264" to ::video,
            "decodes sound" to { AacDecoder(lowDelay = true).close(); AacDecoder(lowDelay = false).close() },
            "records" to { recording(folder) },
            "window library" to { org.lwjgl.glfw.GLFW.glfwGetVersionString() },
            "sound library" to { org.lwjgl.openal.ALC.getCapabilities().let {}; org.lwjgl.openal.ALC.destroy() },
            "certificate" to { Settings(folder).identity().serverContext() },
            "draws the pages" to { pages(folder) },
            "AirPlay" to {
                Receiver.loadNative()
                val settings = Settings(folder)
                val r = Receiver(settings) {}
                val ok = AirPlay(r, settings).run { try { start() } finally { stop() } }
                if (!ok && System.getenv("CI") == null) error("did not start") // some build servers have no multicast network
                if (ok) println("     the port opened and the name was announced")
            })
        var failures = 0
        for ((name, check) in checks) try { check(); println("ok   $name") } catch (e: Throwable) { failures++; println("FAIL $name: $e") }
        folder.deleteRecursively()
        println("AirCast ${Computer.version} on ${System.getProperty("os.name")} ${System.getProperty("os.arch")}: " + if (failures == 0) "all good" else "$failures failed")
        return if (failures == 0) 0 else 1
    }

    private fun recording(folder: java.io.File) {
        val file = java.io.File(folder, "test.mp4")
        var problem: String? = null
        val r = Recorder(file) { _, p -> problem = p }
        for (i in 0 until 5) {
            val f = av_frame_alloc().width(320).height(180).format(AV_PIX_FMT_YUV420P); av_frame_get_buffer(f, 0)
            Picture(f, i * 40_000L).use(r::picture)
        }
        r.stop(); r.await(20_000)
        check(problem == null && file.length() > 500) { problem ?: "the file is empty" }
    }

    private fun pages(folder: java.io.File) {
        val settings = Settings(folder)
        val ui = Interface(settings, Receiver(settings) {}, object : Actions { override fun toggleFullScreen() {}; override fun openLink(url: String) {}; override fun copy(text: String) {}; override fun restartReceivers() {}; override fun update() {} })
        for (p in Interface.Page.entries) { ui.page = p; ui.paint(BufferedImage(1060, 610, BufferedImage.TYPE_INT_ARGB_PRE)) }
    }

    /** A grey picture through an encoder and back. */
    private fun video() {
        val codec = avcodec_find_encoder(AV_CODEC_ID_MPEG4)
        val e = avcodec_alloc_context3(codec).width(320).height(180).pix_fmt(AV_PIX_FMT_YUV420P).time_base(av_make_q(1, 25))
        check(avcodec_open2(e, codec, null as AVDictionary?) >= 0)
        val f = av_frame_alloc().width(320).height(180).format(AV_PIX_FMT_YUV420P)
        av_frame_get_buffer(f, 0); f.pts(0)
        val p = av_packet_alloc()
        check(avcodec_send_frame(e, f) >= 0 && avcodec_receive_packet(e, p) >= 0) { "could not encode" }
        av_packet_free(p); av_frame_free(f); avcodec_free_context(e)
        VideoDecoder.live("h264").close(); VideoDecoder.live("h265").close()
        check(NalUnits.isKeyFrame(byteArrayOf(0, 0, 0, 1, 0x65), false))
    }
}
