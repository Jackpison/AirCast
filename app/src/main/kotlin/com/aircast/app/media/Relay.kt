package com.aircast.app.media

import com.aircast.app.App
import com.aircast.core.AdaptiveBitrate
import com.aircast.core.Cast
import com.aircast.core.CastSender

/** Sends the picture on to a second TV. */
class Relay(
    private val stage: GlStage, private val width: Int, private val height: Int,
    val tv: String, host: String, port: Int, id: String,
    private val askPin: (Boolean) -> String?, private val onEnd: (String?) -> Unit,
) : CastSender.Listener, SurfaceEncoder.Listener {
    private val prefs = App.instance.prefs
    private val sender = CastSender(host, port, prefs.deviceId, prefs.name, "aircast", prefs.pinnedCertificate(id), this)
    private val rate = SurfaceEncoder.bitrateFor(width, height, 30).let { AdaptiveBitrate(800_000, it, it / 2) }
    private var encoder: SurfaceEncoder? = null
    private var output: GlStage.Output? = null
    @Volatile private var audioFormat: Cast.AudioFormat? = null
    private val tick = object : Runnable {
        override fun run() { rate.update(sender.queuedBytes)?.let { encoder?.setBitrate(it) }; App.later(500, this) }
    }
    private val tvId = id

    init { sender.start() }

    fun stop() = sender.close()

    fun sound(at: Long, pcm: ByteArray, sampleRate: Int, channels: Int) {
        val f = Cast.AudioFormat(sampleRate, channels)
        if (f != audioFormat) { audioFormat = f; sender.audio(f) }
        sender.sendAudio(at, pcm)
    }

    override fun onCertificate(fingerprint: String) = prefs.pinCertificate(tvId, fingerprint)
    override fun onPin(retry: Boolean) = askPin(retry)
    override fun onReady() = App.ui {
        try {
            val e = SurfaceEncoder(width, height, 30, rate.bitrate, this)
            encoder = e
            sender.video(Cast.VideoFormat("h264", width, height))
            output = stage.add(e.surface, width, height, timed = true)
            App.later(500, tick)
        } catch (e: Exception) {
            sender.close()
        }
    }
    override fun onKeyFrameNeeded() {
        encoder?.requestKeyFrame()
        // A picture that stands still gives the encoder nothing to make one from.
        stage.again()
    }
    override fun onPicture(data: ByteArray, ptsUs: Long, key: Boolean, config: ByteArray) = sender.sendVideo(ptsUs, key, if (key) config + data else data)
    override fun onFailed(message: String) = sender.close()
    override fun onClosed(error: String?) = App.ui {
        App.cancel(tick)
        val e = encoder
        encoder = null
        output?.let { stage.remove(it) { e?.release() } } ?: e?.release()
        onEnd(error)
    }
}
