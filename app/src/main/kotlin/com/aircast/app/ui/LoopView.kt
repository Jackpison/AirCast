package com.aircast.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import com.aircast.app.App

/**
 * Plays a short silent video over and over, without the pause that players make at the seam: the file starts with a
 * complete picture, so its packets can simply go round. It rests while hidden, and after some minutes without a key.
 */
@SuppressLint("ViewConstructor")
class LoopView(c: Context, private val video: Int, private val videoWidth: Int, private val videoHeight: Int) : TextureView(c), TextureView.SurfaceTextureListener {
    @Volatile private var player: Player? = null
    private val rest = Runnable { stop() }

    init { surfaceTextureListener = this; isOpaque = false; alpha = 0f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** Moves on, for another few minutes. */
    fun play() {
        App.cancel(rest)
        if (!isAvailable || !isShown || windowVisibility != VISIBLE || android.animation.ValueAnimator.getDurationScale() == 0f) return
        App.later(REST_MS, rest)
        if (player == null) player = Player(Surface(surfaceTexture)).apply { start() }
    }

    fun stop() { App.cancel(rest); player?.end(); player = null }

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

    private inner class Player(private val surface: Surface) : Thread("AirCast-loop") {
        @Volatile private var ended = false

        /** Waits, because the surface must not go away under the decoder. */
        fun end() { ended = true; interrupt(); runCatching { join(500) } }

        override fun run() {
            var codec: MediaCodec? = null
            val file = MediaExtractor()
            try {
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
            } catch (e: Exception) { Log.w("AirCast", "The banner stays still", e) } finally {
                runCatching { codec?.stop() }
                codec?.release()
                file.release()
                surface.release()
            }
        }
    }

    private companion object { const val REST_MS = 180_000L }
}
