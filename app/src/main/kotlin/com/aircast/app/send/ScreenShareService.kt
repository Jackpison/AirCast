package com.aircast.app.send

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import com.aircast.app.App
import com.aircast.app.R
import com.aircast.app.Notices
import com.aircast.app.media.SurfaceEncoder
import com.aircast.app.ui.MainActivity
import com.aircast.core.AdaptiveBitrate
import com.aircast.core.Cast
import com.aircast.core.CastSender
import com.aircast.core.SilenceWatch
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Shares this phone's screen with an AirCast TV. */
class ScreenShareService : Service(), CastSender.Listener {
    enum class Phase { IDLE, CONNECTING, WAITING, PIN, SHARING }

    private val app get() = App.instance
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var encoder: SurfaceEncoder? = null
    private var sender: CastSender? = null
    private var sound: Thread? = null
    private var tv: Tv? = null
    private var rate: AdaptiveBitrate? = null
    private var size = 0 to 0
    private var ended = false
    /** Counts the encoders, so that late pictures of a replaced one are not mixed into the next. */
    @Volatile private var current = 0
    @Volatile private var pictures = 0

    /** A screen that stands still gives the encoder nothing to make a key frame from. Attaching it again draws it once more. */
    private val redraw = Runnable {
        if (pictures == picturesWhenAsked) { drawAgain(); encoder?.requestKeyFrame() }
    }
    private var picturesWhenAsked = 0
    private val silence = SilenceWatch()

    private fun drawAgain() {
        val d = display ?: return
        val e = encoder ?: return
        if (ended) return
        d.surface = null
        d.surface = e.surface
    }

    /** Whatever made the picture stop, the TV must not stay frozen until somebody shares again. */
    private fun watchPictures() {
        val now = SystemClock.elapsedRealtime()
        if (!(getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) return silence.reset(pictures, now) // nothing is drawn then
        when (silence.look(pictures, now)) {
            SilenceWatch.Act.NOTHING -> Unit
            SilenceWatch.Act.DRAW_AGAIN -> drawAgain()
            SilenceWatch.Act.REPLACE -> { Log.w("AirCast", "The video encoder is silent at ${size.first}x${size.second}, replacing it"); startPicture() }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            rate?.update(sender?.queuedBytes ?: 0)?.let { encoder?.setBitrate(it) }
            watchPictures()
            App.later(500, this)
        }
    }

    private val turning = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY && display != null && target() != size) startPicture() }
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == ACTION_STOP) { finish(null); return START_NOT_STICKY }
        val consent: Intent? = if (Build.VERSION.SDK_INT >= 33) i?.getParcelableExtra(CONSENT, Intent::class.java)
            else @Suppress("DEPRECATION") i?.getParcelableExtra(CONSENT)
        val tv = Tv(i?.getStringExtra("id") ?: "", i?.getStringExtra("name") ?: "", i?.getStringExtra("host") ?: "", i?.getIntExtra("port", 0) ?: 0)
        if (consent == null || projection != null) { if (projection == null) stopSelf(); return START_NOT_STICKY }
        this.tv = tv
        foreground(tv.name)
        val p = (getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(android.app.Activity.RESULT_OK, consent)
        if (p == null) { finish("Screen capture was not allowed"); return START_NOT_STICKY }
        projection = p
        p.registerCallback(object : MediaProjection.Callback() { override fun onStop() = finish(null) }, null)
        update(Phase.CONNECTING, tv.name)
        sender = CastSender(tv.host, tv.port, app.prefs.deviceId, app.prefs.name, "android", app.prefs.pinnedCertificate(tv.id), this).apply { start() }
        return START_NOT_STICKY
    }

    private fun foreground(name: String) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        val n = Notices.builder(this, Notices.QUIET).setContentTitle("Sharing your screen").setContentText("On $name")
            .setSmallIcon(R.drawable.ic_stat).setOngoing(true).setContentIntent(open).addAction(0, "Stop", stop).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(3, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(3, n)
    }

    private fun target(): Pair<Int, Int> {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        return SurfaceEncoder.fit(m.widthPixels, m.heightPixels, minOf(app.prefs.shareQuality, SurfaceEncoder.limit))
    }

    /** Starts the encoder, or replaces it when the phone turns. */
    private fun startPicture() {
        val (w, h) = target()
        size = w to h
        val fps = sender?.fps ?: 60
        val mine = ++current
        try {
            val top = SurfaceEncoder.bitrateFor(w, h, fps)
            val r = rate ?: AdaptiveBitrate(800_000, top, top / 2).also { rate = it }
            val e = SurfaceEncoder(w, h, fps, r.bitrate, object : SurfaceEncoder.Listener {
                override fun onPicture(data: ByteArray, ptsUs: Long, key: Boolean, config: ByteArray) {
                    if (mine != current) return
                    pictures++
                    sender?.sendVideo(ptsUs, key, if (key) config + data else data)
                }
                override fun onFailed(message: String) { if (mine == current) finish(message) }
            })
            val old = encoder
            encoder = e
            sender?.video(Cast.VideoFormat("h264", w, h))
            val dpi = resources.displayMetrics.densityDpi
            val d = display
            if (d == null) display = projection?.createVirtualDisplay("AirCast", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, e.surface, null, null)
            else { d.surface = null; d.resize(w, h, dpi); d.surface = e.surface }
            old?.release()
        } catch (e: Exception) {
            Log.e("AirCast", "Capture failed", e)
            finish("This phone could not start its video encoder")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startSound() {
        if (Build.VERSION.SDK_INT < 29 || !app.prefs.shareSound || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        val p = projection ?: return
        sound = Thread({
            var record: AudioRecord? = null
            try {
                val capture = AudioPlaybackCaptureConfiguration.Builder(p).addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
                record = AudioRecord.Builder().setAudioPlaybackCaptureConfig(capture).setBufferSizeInBytes(48_000)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(48_000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()).build()
                record.startRecording()
                sender?.audio(Cast.AudioFormat(48_000, 2))
                val block = ByteArray(1920 * 2) // 20 ms
                while (!ended) {
                    val n = record.read(block, 0, block.size)
                    if (n <= 0) break
                    sender?.sendAudio(System.nanoTime() / 1000 - n / 4 * 1_000_000L / 48_000, block.copyOf(n))
                }
            } catch (e: Exception) {
                Log.w("AirCast", "Sharing without sound", e)
            } finally {
                record?.release()
            }
        }, "AirCast-capture").apply { start() }
    }

    override fun onCertificate(fingerprint: String) = app.prefs.pinCertificate(tv!!.id, fingerprint)
    override fun onWaiting() = update(Phase.WAITING, tv!!.name)
    override fun onPin(retry: Boolean): String? {
        pins.clear()
        update(Phase.PIN, tv!!.name, if (retry) "That PIN was wrong. Try the one on the TV now." else null)
        return pins.poll(110, TimeUnit.SECONDS)?.ifEmpty { null }
    }
    override fun onReady() = App.ui {
        if (ended) return@ui
        tv!!.let { app.prefs.lastTv = it.host; app.prefs.lastTvName = it.name; app.prefs.lastTvId = it.id }
        startPicture(); startSound()
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).registerDisplayListener(turning, null)
        App.later(500, tick)
        update(Phase.SHARING, tv!!.name)
    }
    override fun onKeyFrameNeeded() {
        encoder?.requestKeyFrame()
        App.ui { picturesWhenAsked = pictures; App.cancel(redraw); App.later(300, redraw) }
    }
    override fun onClosed(error: String?) = finish(error)

    private fun finish(error: String?) = App.ui {
        if (ended) return@ui
        ended = true
        App.cancel(tick)
        App.cancel(redraw)
        pins.offer("")
        (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(turning)
        sender?.close()
        display?.release()
        encoder?.release()
        projection?.stop()
        update(Phase.IDLE, "", error)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun update(p: Phase, name: String, note: String? = null) = App.ui {
        phase = p; tvName = name; message = note
        onChanged?.invoke()
    }

    companion object {
        private const val ACTION_STOP = "stop"
        private const val CONSENT = "consent"
        private val pins = ArrayBlockingQueue<String>(1)

        var phase = Phase.IDLE; private set
        var tvName = ""; private set
        var message: String? = null; private set
        var onChanged: (() -> Unit)? = null

        fun enterPin(pin: String) { pins.offer(pin) }

        fun start(c: Context, consent: Intent, tv: Tv) {
            message = null
            val i = Intent(c, ScreenShareService::class.java).putExtra(CONSENT, consent)
                .putExtra("id", tv.id).putExtra("name", tv.name).putExtra("host", tv.host).putExtra("port", tv.port)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }

        fun stop(c: Context) { c.startService(Intent(c, ScreenShareService::class.java).setAction(ACTION_STOP)) }
    }
}
