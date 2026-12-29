package com.aircast.app.airplay

import android.util.Log
import com.aircast.app.App
import com.aircast.app.media.AudioOutput
import com.aircast.app.media.Hub
import com.aircast.app.media.MirrorSession
import com.aircast.core.AccessMode
import com.aircast.core.Cast
import com.aircast.core.MediaControl
import com.aircast.core.MediaItemInfo
import com.aircast.core.NalUnits
import com.aircast.core.SyncClock
import com.aircast.core.TrackInfo
import java.io.File

object AirPlayNative {
    init { System.loadLibrary("aircast") }

    /** Called from the library's own threads. Text arrives as UTF-8 bytes. */
    interface Listener {
        fun video(data: ByteArray, ptsUs: Long, h265: Boolean)
        fun videoSize(width: Int, height: Int, h265: Boolean)
        fun videoPaused(paused: Boolean)
        fun audioFormat(ct: Int, samplesPerFrame: Int, withScreen: Boolean)
        fun audio(data: ByteArray, ptsUs: Long, ct: Int)
        fun audioFlush()
        fun volume(gain: Float)
        fun metadata(dmap: ByteArray)
        fun coverArt(image: ByteArray)
        fun progress(position: Double, duration: Double)
        fun clientRequest(id: ByteArray, model: ByteArray, name: ByteArray): Boolean
        fun clientPaired(id: ByteArray, publicKey: ByteArray, name: ByteArray)
        fun clientKnown(publicKey: ByteArray): Boolean
        fun showPin(pin: ByteArray)
        fun mirrorStopped()
        fun allDisconnected()
        fun connectionLost()
        fun playUrl(url: ByteArray, start: Float)
        fun seek(position: Float)
        fun rate(rate: Float)
        fun stopUrl()
        fun playbackInfo(out: DoubleArray)
    }

    /** Returns the port, or a negative error code. */
    external fun start(listener: Listener, name: ByteArray, deviceId: ByteArray, keyFile: String, width: Int, height: Int,
                       fps: Int, h265: Boolean, videoCast: Boolean, requirePin: Boolean, port: Int): Int
    external fun stop()
    external fun disconnectClients()
}

/** Receives screen mirroring, music and video from Apple devices. */
class AirPlayReceiver(private val app: App) : AirPlayNative.Listener {
    private val prefs = app.prefs
    private val media get() = Hub.media
    @Volatile private var client = "Apple device"
    @Volatile private var session: MirrorSession? = null
    @Volatile private var size: Cast.VideoFormat? = null
    @Volatile private var music: Hub.NowPlaying? = null
    @Volatile private var musicOutput: AudioOutput? = null
    @Volatile private var gain = 1f
    @Volatile private var playingUrl = false
    @Volatile private var refusedMirror = false
    @Volatile private var pinShown = false
    private var coding = AudioOutput.Coding.AAC_ELD
    private val musicClock = SyncClock(0)

    fun start(): Boolean {
        val height = prefs.resolution
        val port = AirPlayNative.start(this, prefs.announcedName("AirPlay").toByteArray(), prefs.airPlayId,
            File(app.filesDir, "airplay.pem").path, height * 16 / 9, height, 60,
            h265 = prefs.hevc && height > 1080, videoCast = true, requirePin = prefs.accessMode == AccessMode.PIN, port = 7000)
        Log.i(TAG, "AirPlay started: $port")
        return port > 0
    }

    fun stop() { AirPlayNative.stop(); endAll() }

    private fun endAll() {
        session?.finished(); session = null
        stopMusic()
    }

    private fun drop() { App.background { AirPlayNative.disconnectClients() } }

    // --- Screen ---

    override fun videoSize(width: Int, height: Int, h265: Boolean) {
        val f = Cast.VideoFormat(if (h265) "h265" else "h264", width.coerceAtLeast(16), height.coerceAtLeast(16))
        size = f
        session?.videoFormat(f)
    }

    override fun video(data: ByteArray, ptsUs: Long, h265: Boolean) {
        if (refusedMirror) return
        val s = session ?: Hub.open(client, "AirPlay", askKeyFrame = {}, disconnect = ::drop).also {
            session = it
            if (it == null) { refusedMirror = true; drop(); return }
            stopMusic()
            it.videoFormat(size ?: Cast.VideoFormat(if (h265) "h265" else "h264", 1920, 1080))
            it.setGain(gain)
        }!!
        s.video(ptsUs, NalUnits.isKeyFrame(data, h265), data)
    }

    override fun videoPaused(paused: Boolean) = Unit // the last picture simply stays

    override fun mirrorStopped() { session?.finished(); session = null; refusedMirror = false }

    override fun allDisconnected() {
        endAll()
        if (playingUrl) stopUrl()
        refusedMirror = false
        hidePin()
    }

    override fun connectionLost() = drop()

    // --- Sound ---

    override fun audioFormat(ct: Int, samplesPerFrame: Int, withScreen: Boolean) {
        coding = when (ct) { 2 -> AudioOutput.Coding.ALAC; 4 -> AudioOutput.Coding.AAC_LC; else -> AudioOutput.Coding.AAC_ELD }
        session?.audioFormat(coding, 44_100, 2)
        musicOutput?.setFormat(coding, 44_100, 2)
    }

    override fun audio(data: ByteArray, ptsUs: Long, ct: Int) {
        val s = session
        if (s != null) {
            if (!s.hasAudio) { s.audioFormat(coding, 44_100, 2); s.setGain(gain) }
            s.sound(ptsUs, data)
        } else if (coding != AudioOutput.Coding.AAC_ELD) {
            // AAC-ELD always belongs to a screen that is about to appear.
            val out = musicOutput ?: AudioOutput().also {
                it.setFormat(coding, 44_100, 2); it.setGain(gain)
                musicOutput = it
                musicClock.reset()
                music = Hub.NowPlaying(client).also(Hub::setNowPlaying)
            }
            // Music carries its own lead time, so it only needs a small cushion.
            musicClock.latencyUs = 150_000
            out.submit(data, musicClock.target(ptsUs, System.nanoTime() / 1000))
        }
    }

    override fun audioFlush() { session?.flushAudio(); musicOutput?.flush(); musicClock.reset() }

    override fun volume(gain: Float) {
        this.gain = gain
        session?.setGain(gain)
        musicOutput?.setGain(gain)
    }

    private fun stopMusic() {
        musicOutput?.release(); musicOutput = null
        if (music != null) { music = null; Hub.setNowPlaying(null) }
    }

    /** The viewer closed the music screen. */
    fun stopMusicFromTv() { if (music != null) { stopMusic(); drop() } }

    override fun metadata(dmap: ByteArray) { val t = TrackInfo.parse(dmap); updateMusic { track = t } }
    override fun coverArt(image: ByteArray) = updateMusic { cover = image.takeIf { it.isNotEmpty() } }
    override fun progress(position: Double, duration: Double) = updateMusic {
        positionMs = (position * 1000).toLong(); positionAt = System.nanoTime() / 1_000_000; durationMs = (duration * 1000).toLong()
    }

    private fun updateMusic(change: Hub.NowPlaying.() -> Unit) { music?.let { m -> App.ui { m.change(); Hub.changed() } } }

    // --- Who may connect ---

    override fun clientRequest(id: ByteArray, model: ByteArray, name: ByteArray): Boolean {
        client = String(name).take(60).ifBlank { String(model).ifBlank { "Apple device" } }
        refusedMirror = false
        hidePin()
        if (app.access.mode == AccessMode.PIN) return true // the library has checked it
        // iPhones give up after a while. An answer that comes later still counts for the next try.
        return app.access.ask("airplay:" + String(id), client, "AirPlay", 20_000)
    }

    override fun clientPaired(id: ByteArray, publicKey: ByteArray, name: ByteArray) =
        app.access.remember("airplay-key:" + String(publicKey), String(name))

    override fun clientKnown(publicKey: ByteArray) = app.access.isKnown("airplay-key:" + String(publicKey))

    override fun showPin(pin: ByteArray) { pinShown = true; App.ui { com.aircast.app.Prompts.pin(String(pin)) } }
    private fun hidePin() { if (pinShown) { pinShown = false; App.ui { com.aircast.app.Prompts.pin(null) } } }

    // --- Video sent as a link (YouTube, Safari) ---

    override fun playUrl(url: ByteArray, start: Float) {
        playingUrl = true
        media.onEnded = null
        media.onClosedHere = { playingUrl = false; drop() }
        media.play(MediaItemInfo(String(url), title = "From $client"), (start * 1000).toLong(), from = client)
    }

    override fun seek(position: Float) { if (playingUrl) media.seekTo((position * 1000).toLong()) }
    override fun rate(rate: Float) { if (playingUrl) if (rate == 0f) media.pause() else media.play() }
    override fun stopUrl() { if (playingUrl) { playingUrl = false; media.onClosedHere = null; media.stop() } }

    override fun playbackInfo(out: DoubleArray) {
        val duration = media.durationMs / 1000.0
        val position = media.positionMs / 1000.0
        out[0] = duration; out[1] = position; out[2] = 0.0; out[3] = duration
        out[4] = if (media.state == MediaControl.State.PLAYING) 1.0 else 0.0
        out[5] = if (duration > 0) 1.0 else 0.0
        out[6] = if (media.state == MediaControl.State.LOADING) 1.0 else 0.0
        out[7] = if (media.bufferedMs - media.positionMs > 10_000) 1.0 else 0.0
        out[8] = if (media.finished || !playingUrl) 1.0 else 0.0
    }

    private companion object { const val TAG = "AirCast" }
}
