package com.aircast.app.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface
import com.aircast.core.Cast
import com.aircast.core.H264Order
import com.aircast.core.NalUnits
import com.aircast.core.StallWatch
import java.util.ArrayDeque

/**
 * Decodes one live stream straight onto a [Surface].
 *
 * Pictures wait in [pending] until there is a surface, because an iPhone sends a key frame only when
 * mirroring starts: losing it would leave the screen black.
 */
class VideoDecoder(
    private val software: Boolean,
    /** Whether the sender makes a key frame when asked. Without one, restarting the decoder would lose the picture. */
    private val canAsk: Boolean,
    private val listener: Listener,
) {
    interface Listener {
        fun onPictureSize(width: Int, height: Int)
        fun onFrameShown()
        fun onKeyFrameNeeded()
        fun onDecoderFailed(message: String)
    }

    private class Picture(val data: ByteArray, val key: Boolean, val showAtUs: Long)

    private val thread = HandlerThread("AirCast-video", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)

    // Everything below is only touched on [thread].
    private var format: Cast.VideoFormat? = null
    private var surface: Surface? = null
    private var paced = false
    private var codec: MediaCodec? = null
    private val pending = ArrayDeque<Picture>()
    private val freeInputs = ArrayDeque<Int>()
    private var pendingBytes = 0L
    private var lastPts = 0L
    private var needKey = true
    private var failures = 0
    private var retryAt = 0L
    private var released = false
    private val stall = StallWatch()
    private val checkStall = Runnable {
        if (!released && codec != null && stall.isStuck(nowMs())) {
            Log.w(TAG, "The decoder is stuck at ${format?.width}x${format?.height}, restarting it")
            stopCodec(); clearPending()
            needKey = true
            listener.onKeyFrameNeeded()
        }
    }

    private fun nowMs() = System.nanoTime() / 1_000_000

    /** Looks again after the last picture too: a still screen sends no more that could trigger it. */
    private fun watchStall() {
        if (!canAsk) return
        stall.fed(nowMs())
        checkStall.run()
        handler.removeCallbacks(checkStall)
        handler.postDelayed(checkStall, 5_100)
    }

    fun setFormat(f: Cast.VideoFormat) = handler.post {
        if (f == format) return@post
        // Decoders handle a new size by themselves at the next key frame; only a new codec needs a restart.
        val before = format
        val restart = f.codec != before?.codec
        // Some TVs hang when a phone turns, and would show a frozen picture until the StallWatch steps in.
        val turned = canAsk && codec != null && before != null && (f.width > f.height) != (before.width > before.height)
        format = f
        if (restart) { stopCodec(); clearPending(); needKey = true }
        else if (turned) { stopCodec(); lost() }
        listener.onPictureSize(f.width, f.height)
    }

    /**
     * Switches output without dropping a frame where the hardware allows it.
     * A display shows each picture at its own time. A [GlStage] draws at once, so for that one we hold
     * pictures back ourselves ([pace]) to stay with the sound.
     */
    fun setSurface(s: Surface?, pace: Boolean = false, done: (Boolean) -> Unit = {}) = handler.post {
        val old = surface
        surface = s
        paced = pace
        val c = codec
        var ok = true
        if (s == null) stopCodec()
        else if (c != null && old !== s) {
            try { c.setOutputSurface(s) } catch (e: Exception) {
                Log.w(TAG, "Output switch failed, restarting the decoder", e)
                ok = false
                stopCodec()
                lost()
            }
        }
        feed()
        done(ok)
    }

    fun submit(data: ByteArray, key: Boolean, showAtUs: Long) = handler.post {
        if (released) return@post
        if (needKey && !key) return@post
        needKey = false
        if (key && pending.size > 20) clearPending() // far behind: jump to the fresh picture
        val whole = if (key && format?.codec == "h264") H264Order.promise(data) else data
        pending.add(Picture(whole, key, showAtUs))
        pendingBytes += whole.size
        if (pendingBytes > MAX_PENDING) lost()
        feed()
    }

    /**
     * The next pictures build on one that is gone, so a key frame has to come. An iPhone makes none when asked: its
     * owner would look at a frozen or black screen that says it is connected. Ending it lets them connect again.
     */
    private fun lost() {
        clearPending()
        needKey = true
        if (canAsk) listener.onKeyFrameNeeded() else listener.onDecoderFailed("The picture was interrupted. Please connect again")
    }

    private fun clearPending() { pending.clear(); pendingBytes = 0 }

    private fun feed() {
        if (released) return
        if (codec == null && !startCodec()) return
        val c = codec ?: return
        try {
            while (pending.isNotEmpty() && freeInputs.isNotEmpty()) {
                val picture = pending.poll()!!
                pendingBytes -= picture.data.size
                val index = freeInputs.poll()!!
                val buffer = c.getInputBuffer(index)!!
                if (picture.data.size > buffer.capacity()) {
                    Log.w(TAG, "Picture of ${picture.data.size} bytes does not fit")
                    c.queueInputBuffer(index, 0, 0, lastPts, 0)
                    lost()
                    continue
                }
                buffer.clear()
                buffer.put(picture.data)
                // The timestamp is the moment to show the picture, so output needs no bookkeeping.
                lastPts = maxOf(picture.showAtUs, lastPts + 1)
                c.queueInputBuffer(index, 0, picture.data.size, lastPts,
                    if (picture.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                watchStall()
                if (c !== codec) return
            }
        } catch (e: IllegalStateException) {
            failed(e)
        }
    }

    private fun startCodec(): Boolean {
        val f = format ?: return false
        val s = surface?.takeIf { it.isValid } ?: return false
        if (nowMs() < retryAt) return false
        val first = pending.peek() ?: return false
        val mime = MIME.getValue(f.codec)
        val media = MediaFormat.createVideoFormat(mime, f.width, f.height).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (f.codec != "vp8") NalUnits.parameterSets(first.data, f.codec == "h265")?.forEachIndexed { i, set ->
                setByteBuffer("csd-$i", java.nio.ByteBuffer.wrap(set))
            }
        }
        try {
            val c = create(mime)
            codec = c
            val info = c.codecInfo.getCapabilitiesForType(mime)
            if (Build.VERSION.SDK_INT >= 30 && info.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)) {
                media.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            if (info.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_AdaptivePlayback)) {
                val v = info.videoCapabilities
                media.setInteger(MediaFormat.KEY_MAX_WIDTH, maxOf(f.width, minOf(1920, v.supportedWidths.upper)))
                media.setInteger(MediaFormat.KEY_MAX_HEIGHT, maxOf(f.height, minOf(1920, v.supportedHeights.upper)))
            }
            c.setCallback(callback, handler)
            try { c.configure(media, s, null, 0) } catch (e: Exception) {
                // Some decoders reject the optional hints. Try again with the bare minimum.
                Log.w(TAG, "Plain retry after ${e.message}")
                c.reset()
                c.setCallback(callback, handler)
                c.configure(MediaFormat.createVideoFormat(mime, f.width, f.height).apply {
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
                }, s, null, 0)
            }
            c.setVideoScalingMode(MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            c.start()
            Log.i(TAG, "Decoding ${f.codec} ${f.width}x${f.height} with ${c.name}")
            return true
        } catch (e: Exception) {
            // The video chip may still be busy with the connection before this one. The first pictures wait meanwhile.
            Log.w(TAG, "The decoder did not start", e)
            stopCodec()
            if (++failures > 4) { clearPending(); needKey = true; listener.onDecoderFailed(cannotPlay()); return false }
            val wait = 200L * failures
            retryAt = nowMs() + wait
            handler.postDelayed(::feed, wait + 1)
            return false
        }
    }

    private fun create(mime: String): MediaCodec {
        if (software) softwareDecoder(mime)?.let { return MediaCodec.createByCodecName(it) }
        return MediaCodec.createDecoderByType(mime)
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) {
            if (c !== codec) return
            freeInputs.add(index)
            feed()
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (c !== codec) return
            stall.gave()
            val at = info.presentationTimeUs
            val wait = at / 1000 - System.nanoTime() / 1_000_000
            if (paced && wait in 2..1000) handler.postDelayed({ show(c, index, at) }, wait) else show(c, index, at)
        }

        private fun show(c: MediaCodec, index: Int, atUs: Long) {
            if (c !== codec) return
            try {
                val now = System.nanoTime()
                val at = atUs * 1000
                // Late pictures go out at once; the display drops any that a newer one overtakes.
                c.releaseOutputBuffer(index, if (at in now..now + 1_000_000_000L) at else now)
                failures = 0
                listener.onFrameShown()
            } catch (e: IllegalStateException) { failed(e) }
        }

        override fun onOutputFormatChanged(c: MediaCodec, f: MediaFormat) {
            var w = f.getInteger(MediaFormat.KEY_WIDTH)
            var h = f.getInteger(MediaFormat.KEY_HEIGHT)
            if (f.containsKey("crop-right") && f.containsKey("crop-left")) w = f.getInteger("crop-right") - f.getInteger("crop-left") + 1
            if (f.containsKey("crop-bottom") && f.containsKey("crop-top")) h = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1
            if (w > 0 && h > 0) listener.onPictureSize(w, h)
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) { if (c === codec) failed(e) }
    }

    private fun failed(e: Exception) {
        Log.e(TAG, "Decoder failed", e)
        stopCodec()
        if (++failures > 3) { clearPending(); needKey = true; listener.onDecoderFailed(cannotPlay()) } else lost()
    }

    private fun cannotPlay() = "This device cannot play the picture it was sent (${format?.codec} ${format?.width}x${format?.height})"

    private fun stopCodec() {
        stall.reset()
        freeInputs.clear()
        codec?.let { c ->
            codec = null
            runCatching { c.stop() }
            runCatching { c.release() }
        }
    }

    fun release() {
        handler.post {
            released = true
            stopCodec(); clearPending()
            surface = null
            thread.quitSafely()
        }
    }

    companion object {
        private const val TAG = "AirCastVideo"
        private const val MAX_PENDING = 48L * 1024 * 1024
        val MIME = mapOf("h264" to MediaFormat.MIMETYPE_VIDEO_AVC, "h265" to MediaFormat.MIMETYPE_VIDEO_HEVC,
            "vp8" to MediaFormat.MIMETYPE_VIDEO_VP8)

        private fun isSoftware(i: MediaCodecInfo) = if (Build.VERSION.SDK_INT >= 29) i.isSoftwareOnly
        else i.name.startsWith("OMX.google.") || i.name.startsWith("c2.android.")

        private fun decoders(mime: String) = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(mime, true) } }

        private fun softwareDecoder(mime: String) = decoders(mime).firstOrNull(::isSoftware)?.name

        /** Largest picture the hardware decodes at [fps], as a height such as 1080 or 2160; 0 when there is no hardware decoder. */
        fun hardwareLimit(codec: String, fps: Double): Int {
            val mime = MIME.getValue(codec)
            val caps = decoders(mime).filterNot(::isSoftware).mapNotNull { it.getCapabilitiesForType(mime).videoCapabilities }
            return listOf(3840 to 2160, 2560 to 1440, 1920 to 1080, 1280 to 720)
                .firstOrNull { (w, h) -> caps.any { runCatching { it.areSizeAndRateSupported(w, h, fps) }.getOrDefault(false) } }?.second ?: 0
        }
    }
}
