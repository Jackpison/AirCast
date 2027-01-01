package com.aircast.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.provider.Settings
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import com.aircast.app.App
import com.aircast.app.R
import com.aircast.app.media.Hub

/** False when animations are switched off in the settings of the device. */
fun animates(c: Context) = Settings.Global.getFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f

/** Threads of light behind words. It takes the size of its frame, and never asks for any itself. */
@SuppressLint("ViewConstructor")
class Backdrop(ui: Ui) : FrameLayout(ui.c) {
    init {
        // The still picture shows at once, and stays on devices that have no decoder to spare.
        addView(ImageView(context).apply { setImageResource(R.drawable.threads); scaleType = ImageView.ScaleType.CENTER_CROP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, Ui.fill())
        addView(LoopView(context, R.raw.threads, 1344, 448), Ui.fill())
        addView(View(context).apply {
            background = GradientDrawable(if (ui.compact) GradientDrawable.Orientation.BOTTOM_TOP else GradientDrawable.Orientation.LEFT_RIGHT,
                if (ui.compact) intArrayOf(0xF20E0E0E.toInt(), 0x990E0E0E.toInt(), 0x000E0E0E) else intArrayOf(0xE60E0E0E.toInt(), 0x800E0E0E.toInt(), 0x000E0E0E)).apply {
                cornerRadius = ui.dp(if (ui.compact) 18 else 22).toFloat(); setStroke(maxOf(1, ui.dp(1)), 0xFF2A2A2A.toInt())
            }
        }, Ui.fill())
    }

    override fun onMeasure(w: Int, h: Int) =
        if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) super.onMeasure(w, h) else setMeasuredDimension(getDefaultSize(0, w), 0)
}

/**
 * Plays a short silent video over and over, without the pause that players make at the seam: the file starts with a
 * complete picture, so its packets can simply go round. It rests while hidden or covered, while a device shares its screen,
 * and after some minutes without the remote. A small TV stick needs its video chip for the picture that is about to come.
 */
@SuppressLint("ViewConstructor")
class LoopView(c: Context, private val video: Int, private val videoWidth: Int, private val videoHeight: Int) : TextureView(c), TextureView.SurfaceTextureListener {
    private var player: Player? = null
    private var before: Player? = null // may still hold the surface on a slow device
    private var failures = 0
    private val rest = Runnable { stop() }
    private val retry = Runnable { play() }
    private val moved = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> play() } // every step of the remote

    init { surfaceTextureListener = this; isOpaque = false; alpha = 0f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Moves on, for another few minutes. */
    fun play() {
        App.cancel(rest)
        if (!isAvailable || !isShown || windowVisibility != VISIBLE || !Hub.isIdle || (context as? PromptActivity)?.isCovered == true || !animates(context)) return
        current = this
        App.later(REST_MS, rest)
        if (player == null) player = Player(Surface(surfaceTexture), before).apply { start() }
    }

    fun stop() { App.cancel(rest); App.cancel(retry); player?.let { it.end(); before = it }; player = null }

    /** Without this, one bad moment would leave the picture still until the page is left. */
    private fun failed(p: Player) {
        if (player !== p) return
        before = p; player = null
        if (++failures < 5) App.later(RETRY_MS, retry)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnGlobalFocusChangeListener(moved) }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalFocusChangeListener(moved); super.onDetachedFromWindow() }
    override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) { cover(w, h); play() }
    override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = cover(w, h)
    override fun onSurfaceTextureUpdated(s: SurfaceTexture) { if (alpha == 0f) animate().alpha(1f).setDuration(600).start() }
    override fun onSurfaceTextureDestroyed(s: SurfaceTexture): Boolean { stop(); return true }
    override fun onVisibilityChanged(v: View, visibility: Int) { super.onVisibilityChanged(v, visibility); if (visibility == VISIBLE) play() else stop() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); if (visibility == VISIBLE) play() else stop() }

    /** Fills the view and cuts off what does not fit. */
    private fun cover(w: Int, h: Int) {
        val scale = maxOf(w.toFloat() / videoWidth, h.toFloat() / videoHeight)
        setTransform(Matrix().apply { setScale(videoWidth * scale / w, videoHeight * scale / h, w / 2f, h / 2f) })
    }

    private inner class Player(private val surface: Surface, private var before: Player?) : Thread("AirCast-loop") {
        @Volatile private var ended = false

        /** Waits, because the surface must not go away under the decoder. */
        fun end() { ended = true; interrupt(); runCatching { join(500) } }

        override fun run() {
            var codec: MediaCodec? = null
            val file = MediaExtractor()
            try {
                before?.join(); before = null
                context.resources.openRawResourceFd(video).use { file.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                val format = file.getTrackFormat(0)
                file.selectTrack(0)
                codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).apply { configure(format, surface, null, 0); start() }
                val info = MediaCodec.BufferInfo()
                val length = format.getLong(MediaFormat.KEY_DURATION)
                var round = 0L
                var began = 0L
                while (!ended) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        var n = file.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) { round++; file.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC); n = file.readSampleData(codec.getInputBuffer(i)!!, 0) }
                        codec.queueInputBuffer(i, 0, maxOf(n, 0), file.sampleTime + round * length, 0)
                        file.advance()
                    }
                    val o = codec.dequeueOutputBuffer(info, 5_000)
                    if (o < 0) continue
                    val now = System.nanoTime() / 1000
                    if (began == 0L || now - began - info.presentationTimeUs > 200_000) began = now - info.presentationTimeUs // the device was busy: go on from here
                    val wait = began + info.presentationTimeUs - now
                    if (wait > 1000) sleep(wait / 1000)
                    codec.releaseOutputBuffer(o, true)
                }
            } catch (_: InterruptedException) {
            } catch (e: Exception) { Log.w("AirCast", "The banner did not start", e); App.ui { failed(this) } } finally {
                runCatching { codec?.stop() }
                codec?.release()
                file.release()
                surface.release()
            }
        }
    }

    companion object {
        private const val REST_MS = 180_000L
        private const val RETRY_MS = 3_000L
        private var current: LoopView? = null

        /** Frees the video chip at once. The next step of the remote starts the banner again, if nothing speaks against it. */
        fun restNow() { current?.stop(); current = null }
    }
}
