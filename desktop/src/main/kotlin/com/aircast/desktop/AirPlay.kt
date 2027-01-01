package com.aircast.desktop

import com.aircast.core.AccessControl
import com.aircast.core.AccessMode
import com.aircast.core.AirPlayNative
import com.aircast.core.Approval
import com.aircast.core.Cast
import com.aircast.core.MediaControl
import com.aircast.core.MediaItemInfo
import com.aircast.core.NalUnits
import com.aircast.core.SyncClock
import com.aircast.core.TrackInfo
import com.aircast.core.isWebLink
import java.util.Locale

/** Receives screen mirroring, music and video from Apple devices. */
class AirPlay(private val receiver: Receiver, private val settings: Settings) : AirPlayNative.Listener {
    class Music(val from: String) {
        @Volatile var track = TrackInfo()
        @Volatile var cover: ByteArray? = null
    }

    private val access get() = receiver.access
    private val media get() = receiver.media
    @Volatile private var client = "Apple device"
    @Volatile private var screen: Screen? = null
    @Volatile private var size: Cast.VideoFormat? = null
    @Volatile private var output: AudioOutput? = null
    @Volatile private var gain = 1f
    @Volatile private var playingUrl = false
    @Volatile private var refused = false
    @Volatile private var pinShown = false
    private val approval = Approval(receiver.access) { allowed -> if (!allowed) { refused = true; drop() } }
    private var coding = AudioOutput.Coding.AAC_ELD
    private val musicClock = SyncClock(150_000)

    fun start(): Boolean {
        val height = settings.resolution.takeIf { it > 0 } ?: if (Computer.isSmall) 1080 else receiver.displayHeight.coerceIn(720, 2160)
        return AirPlayNative.start(this, settings.name.toByteArray(), settings.airPlayId, settings.airPlayKey.path, height * 16 / 9, height, settings.fps,
            h265 = height > 1080, videoCast = true, requirePin = access.mode == AccessMode.PIN, port = 7000, languages = Locale.getDefault().toLanguageTag(), address = receiver.address?.address ?: ByteArray(0)) > 0
    }

    fun stop() { access.cancel(); AirPlayNative.stop(); endAll() }

    private fun endAll() { screen?.finished(); screen = null; stopMusic() }
    private fun drop() { Thread { AirPlayNative.disconnectClients() }.apply { isDaemon = true }.start() }

    override fun videoSize(width: Int, height: Int, h265: Boolean) {
        if (approval.hold(0) { videoSize(width, height, h265) }) return
        val f = Cast.VideoFormat(if (h265) "h265" else "h264", width.coerceAtLeast(16), height.coerceAtLeast(16))
        size = f
        screen?.videoFormat(f)
    }

    override fun video(data: ByteArray, ptsUs: Long, h265: Boolean) {
        if (approval.hold(data.size) { video(data, ptsUs, h265) }) return
        if (refused) return
        val s = screen ?: receiver.open(client, "AirPlay", askKeyFrame = {}, disconnect = ::drop).also {
            screen = it
            if (it == null) { refused = true; drop(); return }
            stopMusic()
            it.videoFormat(size ?: Cast.VideoFormat(if (h265) "h265" else "h264", 1920, 1080))
            it.setGain(gain)
        }!!
        s.video(ptsUs, NalUnits.isKeyFrame(data, h265), data)
    }

    override fun videoPaused(paused: Boolean) = Unit
    override fun mirrorStopped() { approval.drop(); screen?.finished(); screen = null; refused = false }
    override fun allDisconnected() { approval.cancel(); endAll(); if (playingUrl) stopUrl(); refused = false; hidePin() }

    override fun audioFormat(ct: Int, samplesPerFrame: Int, withScreen: Boolean) {
        coding = when (ct) { 2 -> AudioOutput.Coding.ALAC; 4 -> AudioOutput.Coding.AAC_LC; else -> AudioOutput.Coding.AAC_ELD }
        screen?.soundFormat(coding, 44_100, 2)
        output?.setFormat(coding, 44_100, 2)
    }

    override fun audio(data: ByteArray, ptsUs: Long, ct: Int) {
        if (refused || approval.isWaiting) return
        val s = screen
        if (s != null) {
            if (!s.hasSound) { s.soundFormat(coding, 44_100, 2); s.setGain(gain) }
            s.sound(ptsUs, data)
        } else if (coding != AudioOutput.Coding.AAC_ELD) { // AAC-ELD always belongs to a screen that is about to appear
            val out = output ?: AudioOutput().also { it.setFormat(coding, 44_100, 2); it.setGain(gain); output = it; musicClock.reset(); receiver.showMusic(Music(client)) }
            out.submit(data, musicClock.target(ptsUs, System.nanoTime() / 1000))
        }
    }

    override fun audioFlush() { screen?.flushSound(); output?.flush(); musicClock.reset() }
    override fun volume(gain: Float) { this.gain = gain; screen?.setGain(gain); output?.setGain(gain) }

    private fun stopMusic() { output?.release(); output = null; if (receiver.music != null) receiver.showMusic(null) }
    fun stopMusicHere() { if (output != null) { stopMusic(); drop() } }

    override fun metadata(dmap: ByteArray) { receiver.music?.let { it.track = TrackInfo.parse(dmap); receiver.showMusic(it) } }
    override fun coverArt(image: ByteArray) { receiver.music?.let { it.cover = image.takeIf { i -> i.isNotEmpty() }; receiver.showMusic(it) } }
    override fun progress(position: Double, duration: Double) = Unit

    override fun clientRequest(id: ByteArray, model: ByteArray, name: ByteArray): Boolean {
        val who = AccessControl.cleanName(String(name).ifBlank { String(model).ifBlank { "Apple device" } })
        val key = "airplay:" + String(id)
        val allowed = when {
            access.mode == AccessMode.PIN -> true // the library has checked it
            access.mode == AccessMode.OPEN || access.isKnown(key) -> true
            // Waiting here would freeze the device that is already sharing. A yes counts for the next try.
            screen != null || output != null || playingUrl || (approval.isWaiting && !approval.isAbout(key)) -> { Thread { access.askForNextTry(key, who, "AirPlay") }.apply { isDaemon = true }.start(); false }
            name.isEmpty() -> access.ask(key, who, "AirPlay", 20_000) // only a link: nothing shows yet
            else -> approval.begin(key, who)
        }
        if (allowed) { client = who; refused = false; hidePin() }
        return allowed
    }

    override fun clientPaired(id: ByteArray, publicKey: ByteArray, name: ByteArray) = access.remember("airplay-key:" + String(publicKey), AccessControl.cleanName(String(name)))
    override fun clientKnown(publicKey: ByteArray) = access.isKnown("airplay-key:" + String(publicKey))
    override fun showPin(pin: ByteArray) { pinShown = true; access.onPin?.invoke(String(pin)) }
    private fun hidePin() { if (pinShown) { pinShown = false; access.onPin?.invoke(null) } }

    override fun playUrl(url: ByteArray, start: Float) {
        val link = String(url)
        if (!isWebLink(link) || !approval.await { !refused }) return
        playingUrl = true
        media.onClosedHere = { playingUrl = false; drop() }
        media.play(MediaItemInfo(link, title = "From $client"), (start * 1000).toLong())
    }

    override fun seek(position: Float) { if (playingUrl) media.seekTo((position * 1000).toLong()) }
    override fun rate(rate: Float) { if (playingUrl) if (rate == 0f) media.pause() else media.play() }
    override fun stopUrl() { if (playingUrl) { playingUrl = false; media.onClosedHere = null; media.stop() } }

    override fun playbackInfo(out: DoubleArray) {
        val duration = media.durationMs / 1000.0
        out[0] = duration; out[1] = media.positionMs / 1000.0; out[2] = 0.0; out[3] = duration
        out[4] = if (media.state == MediaControl.State.PLAYING) 1.0 else 0.0
        out[5] = if (duration > 0) 1.0 else 0.0
        out[6] = if (media.state == MediaControl.State.LOADING) 1.0 else 0.0
        out[7] = 0.0
        out[8] = if (media.finished || !playingUrl) 1.0 else 0.0
    }
}
