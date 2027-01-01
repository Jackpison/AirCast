package com.aircast.app.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.util.Log
import android.view.Surface

/** Hardware H.264 encoder fed through [surface]. Callbacks arrive on its own thread. */
class SurfaceEncoder(val width: Int, val height: Int, fps: Int, bitrate: Int, private val listener: Listener) {
    interface Listener {
        fun onFormat(format: MediaFormat) {}
        /** [data] is Annex B. [config] holds SPS and PPS, which key frames need in front when streaming. */
        fun onPicture(data: ByteArray, ptsUs: Long, key: Boolean, config: ByteArray)
        fun onFailed(message: String)
    }

    private val thread = HandlerThread("AirCast-encoder", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val codec: MediaCodec
    val surface: Surface
    private var config = ByteArray(0)
    @Volatile private var released = false

    init {
        var created: MediaCodec? = null
        try {
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            created = c
            c.setCallback(callback(), Handler(thread.looper))
            c.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                // The phone draws as often as it likes. This leaves out what was not asked for.
                if (fps < 60) setFloat("max-fps-to-encoder", fps.toFloat()) // MediaFormat names it since Android 10
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 4)
                setInteger(MediaFormat.KEY_PRIORITY, 0)
                // A still screen produces no frames; repeating the last one keeps the far side alive.
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 200_000)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = c.createInputSurface()
            c.start()
            codec = c
        } catch (e: Exception) {
            created?.release()
            thread.quitSafely()
            throw e
        }
    }

    private fun callback() = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (released) return
            try {
                val data = ByteArray(info.size)
                c.getOutputBuffer(index)!!.apply { position(info.offset); get(data) }
                c.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) config = data
                else if (data.isNotEmpty()) listener.onPicture(data, info.presentationTimeUs,
                    info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, config)
            } catch (e: IllegalStateException) {
                if (!released) listener.onFailed("The video encoder stopped")
            }
        }

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            if (config.isEmpty()) config = listOf("csd-0", "csd-1").mapNotNull { format.getByteBuffer(it) }
                .fold(ByteArray(0)) { all, b -> all + ByteArray(b.remaining()).also { b.duplicate().get(it) } }
            listener.onFormat(format)
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            Log.e("AirCastEncoder", "Encoder failed", e)
            if (!released) listener.onFailed("The video encoder stopped")
        }
    }

    fun requestKeyFrame() = set(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
    fun setBitrate(bitrate: Int) = set(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrate)

    private fun set(key: String, value: Int) {
        if (!released) runCatching { codec.setParameters(Bundle().apply { putInt(key, value) }) }
    }

    fun release() {
        if (released) return
        released = true
        Handler(thread.looper).post {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            surface.release()
            thread.quitSafely()
        }
    }

    companion object {
        /** Fits a picture into a [maxHeight]-class frame ("1080" means 1920x1080 or 1080x1920), in encoder-friendly multiples. */
        fun fit(width: Int, height: Int, maxHeight: Int): Pair<Int, Int> {
            val long = maxHeight * 16 / 9
            val scale = minOf(1f, long.toFloat() / maxOf(width, height), maxHeight.toFloat() / minOf(width, height))
            fun round(v: Int) = ((v * scale).toInt() / 16 * 16).coerceAtLeast(16)
            return round(width) to round(height)
        }

        /** Largest picture height the hardware encodes at 30 fps. */
        val limit: Int by lazy {
            val caps = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes }
                .mapNotNull { it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities }
            listOf(2160, 1440, 1080, 720).firstOrNull { h -> caps.any { runCatching { it.areSizeAndRateSupported(h * 16 / 9, h / 16 * 16, 30.0) }.getOrDefault(false) } } ?: 720
        }

        fun bitrateFor(width: Int, height: Int, fps: Int) =
            (width.toLong() * height * fps * 12 / 100).coerceIn(1_500_000, 40_000_000).toInt()
    }
}
