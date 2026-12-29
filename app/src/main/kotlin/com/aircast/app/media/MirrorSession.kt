package com.aircast.app.media

import android.view.Surface
import com.aircast.app.App
import com.aircast.core.AdaptiveBitrate
import com.aircast.core.Cast
import com.aircast.core.CastSender
import com.aircast.core.SyncClock
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** One device's live screen on this TV, from any protocol. */
class MirrorSession(
    val name: String,
    val via: String,
    private val askKeyFrame: () -> Unit,
    /** Ends the connection to the sender. */
    private val disconnect: () -> Unit,
) {
    interface View {
        fun onPictureSize(session: MirrorSession)
        fun onChanged(session: MirrorSession)
        fun onMessage(text: String)
    }

    private val prefs = App.instance.prefs
    private val clock = SyncClock(prefs.delayMs * 1000L)
    private val bytes = AtomicLong()
    private val frames = AtomicLong()
    private var statsAt = System.nanoTime()

    @Volatile var view: View? = null
    @Volatile var pictureWidth = 0; private set
    @Volatile var pictureHeight = 0; private set
    @Volatile var ended = false; private set
    @Volatile var hasAudio = false; private set
    var turns = 0; private set
    var muted = false; private set
    var recorder: Recorder? = null; private set
    var relay: Relay? = null; private set

    private var surface: Surface? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var stage: GlStage? = null
    private var display: GlStage.Output? = null
    private var recordEncoder: SurfaceEncoder? = null
    private var recordOutput: GlStage.Output? = null

    val aspect: Float
        get() {
            if (pictureWidth == 0 || pictureHeight == 0) return 16f / 9
            val a = pictureWidth.toFloat() / pictureHeight
            return if (turns % 2 == 1) 1 / a else a
        }

    private val audio = lazy { AudioOutput().also { it.setMuted(muted); hasAudio = true; App.ui { view?.onChanged(this) } } }

    private val decoder = VideoDecoder(!prefs.hardware, object : VideoDecoder.Listener {
        override fun onPictureSize(width: Int, height: Int) {
            if (width == pictureWidth && height == pictureHeight) return
            pictureWidth = width; pictureHeight = height
            App.ui { stage?.setPicture(width, height); view?.onPictureSize(this@MirrorSession) }
        }
        override fun onFrameShown() { frames.incrementAndGet() }
        override fun onKeyFrameNeeded() = askKeyFrame()
        override fun onDecoderFailed(message: String) = App.ui { view?.onMessage(message); end() }
    })

    // --- From the network, on any thread ---

    fun videoFormat(f: Cast.VideoFormat) { decoder.setFormat(f) }

    fun video(ptsUs: Long, key: Boolean, data: ByteArray) {
        if (ended) return
        bytes.addAndGet(data.size.toLong())
        decoder.submit(data, key, clock.target(ptsUs, System.nanoTime() / 1000))
    }

    fun audioFormat(coding: AudioOutput.Coding, rate: Int, channels: Int) { if (!ended) audio.value.setFormat(coding, rate, channels) }

    fun sound(ptsUs: Long, data: ByteArray) {
        if (ended || !audio.isInitialized()) return
        bytes.addAndGet(data.size.toLong())
        audio.value.submit(data, clock.target(ptsUs, System.nanoTime() / 1000))
    }

    fun flushAudio() { if (audio.isInitialized()) audio.value.flush() }
    fun setGain(gain: Float) { if (audio.isInitialized()) audio.value.setGain(gain) }

    // --- From the UI, on the main thread ---

    fun setMuted(m: Boolean) {
        muted = m
        if (audio.isInitialized()) audio.value.setMuted(m)
        view?.onChanged(this)
    }

    /** Megabits per second and frames per second since the last call. */
    fun stats(): Pair<Float, Int> {
        val now = System.nanoTime()
        val seconds = (now - statsAt) / 1e9f
        statsAt = now
        return bytes.getAndSet(0) * 8 / seconds / 1e6f to (frames.getAndSet(0) / seconds + 0.5f).toInt()
    }

    fun attach(s: Surface, width: Int, height: Int) {
        surfaceWidth = width; surfaceHeight = height
        if (surface === s) return
        surface = s
        val g = stage
        if (g == null) decoder.setSurface(s)
        else { display?.let { g.remove(it) }; display = g.add(s, width, height, timed = false) }
    }

    fun detach(s: Surface) {
        if (surface !== s) return
        surface = null
        val g = stage
        if (g == null) decoder.setSurface(null) else display?.let { g.remove(it); display = null }
    }

    /** Moves decoding onto the GL stage, for whatever needs more than a plain picture. */
    private fun withStage(block: (GlStage) -> Unit) {
        stage?.let { return block(it) }
        val screen = surface ?: return
        val g = GlStage()
        g.open(pictureWidth.coerceAtLeast(16), pictureHeight.coerceAtLeast(16)) { input ->
            App.ui {
                if (ended || input == null) { g.close(); if (input == null) view?.onMessage("This device cannot do that"); return@ui }
                decoder.setSurface(input, pace = true) {
                    App.ui {
                        if (ended) { g.close(); return@ui }
                        stage = g
                        // Another surface may have replaced this one while we waited.
                        (surface ?: screen).takeIf { it.isValid }?.let { display = g.add(it, surfaceWidth, surfaceHeight, timed = false) }
                        block(g)
                    }
                }
            }
        }
    }

    fun rotate() = withStage {
        turns = (turns + 1) % 4
        it.setRotation(turns)
        view?.onPictureSize(this)
    }

    private fun updateTap() {
        if (!audio.isInitialized()) return
        val r = recorder
        val out = relay
        audio.value.tap = if (r == null && out == null) null else { at, pcm, rate, channels ->
            r?.sound(at, pcm, rate, channels)
            out?.sound(at, pcm, rate, channels)
        }
    }

    fun startRecording() = withStage { g ->
        if (recorder != null) return@withStage
        try {
            val sideways = turns % 2 == 1
            val (w, h) = SurfaceEncoder.fit(if (sideways) pictureHeight else pictureWidth, if (sideways) pictureWidth else pictureHeight, prefs.recordHeight)
            val r = Recorder(Recordings.newFile(name)) { message -> App.ui { stopRecording(); view?.onMessage(message) } }
            val e = try { SurfaceEncoder(w, h, 30, SurfaceEncoder.bitrateFor(w, h, 30), r) } catch (e: Exception) { r.finish {}; throw e }
            recorder = r
            recordEncoder = e
            recordOutput = g.add(e.surface, w, h, timed = true)
            updateTap()
            view?.onChanged(this)
        } catch (e: Exception) {
            android.util.Log.e("AirCast", "Recording did not start", e)
            view?.onMessage("Recording is not available on this device")
        }
    }

    fun stopRecording() {
        val r = recorder ?: return
        recorder = null
        updateTap()
        val e = recordEncoder
        recordEncoder = null
        recordOutput?.let { stage?.remove(it) { e?.release() } } ?: e?.release()
        recordOutput = null
        // The last pictures are still on their way out of the encoder.
        App.later(300) { r.finish { file -> App.ui { view?.onMessage(if (file != null) "Saved in Media › Recordings" else "Nothing was recorded") } } }
        view?.onChanged(this)
    }

    fun startRelay(tv: String, host: String, port: Int, id: String, askPin: (retry: Boolean) -> String?) = withStage { g ->
        if (relay != null) return@withStage
        val sideways = turns % 2 == 1
        val (w, h) = SurfaceEncoder.fit(if (sideways) pictureHeight else pictureWidth, if (sideways) pictureWidth else pictureHeight, 1080)
        relay = Relay(g, w, h, tv, host, port, id, askPin) { message ->
            relay = null
            updateTap()
            view?.onChanged(this)
            if (message != null) view?.onMessage(message)
        }
        updateTap()
        view?.onChanged(this)
    }

    fun stopRelay() { relay?.stop() }

    /** Ends the session from this side. */
    fun end() { if (!ended) { finished(); disconnect() } }

    /** The sender has gone; release everything. */
    fun finished() {
        if (ended) return
        ended = true
        App.ui {
            stopRecording(); stopRelay()
            surface = null
            decoder.release()
            if (audio.isInitialized()) audio.value.release()
            val g = stage
            stage = null
            if (g != null) App.later(200) { g.close() } // after the decoder has let go of it
            Hub.remove(this)
        }
    }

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
        override fun onKeyFrameNeeded() { encoder?.requestKeyFrame() }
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
}

object Recordings {
    val folder: File get() = File(App.instance.filesDir, "recordings").apply { mkdirs() }

    fun list(): List<File> = folder.listFiles { f -> f.extension == "mp4" }.orEmpty().sortedByDescending { it.lastModified() }

    fun newFile(from: String): File {
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date())
        return File(folder, "$time ${from.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(30)}".trim() + ".mp4")
    }

    /** Copies a private recording to the public Movies folder. Blocks. */
    fun export(file: File) {
        val app = App.instance
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Movies/AirCast")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = app.contentResolver
            val uri = resolver.insert(android.provider.MediaStore.Video.Media.getContentUri("external_primary"), values)
                ?: throw java.io.IOException("No public storage")
            try {
                resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES), "AirCast")
            dir.mkdirs()
            val copy = File(dir, file.name)
            file.copyTo(copy, overwrite = true)
            android.media.MediaScannerConnection.scanFile(app, arrayOf(copy.path), arrayOf("video/mp4"), null)
        }
    }
}
