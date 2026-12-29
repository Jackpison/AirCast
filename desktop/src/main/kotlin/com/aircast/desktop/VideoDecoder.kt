package com.aircast.desktop

import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVCodecParameters
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swscale.*
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import java.util.concurrent.atomic.AtomicBoolean

/** One decoded picture in YUV 4:2:0. It holds decoder memory until it is closed. */
class Picture(val frame: AVFrame, val showAtUs: Long) : AutoCloseable {
    private val closed = AtomicBoolean()
    val width get() = frame.width()
    val height get() = frame.height()
    val fullRange get() = frame.color_range() == AVCOL_RANGE_JPEG
    val hd get() = frame.colorspace() == AVCOL_SPC_BT709 || (frame.colorspace() == AVCOL_SPC_UNSPECIFIED && frame.height() >= 720)
    override fun close() { if (closed.compareAndSet(false, true)) av_frame_free(frame) }
}

class DecodingFailed(message: String) : Exception(message)

/** Turns H.264, HEVC and whatever video files use into pictures. Not thread-safe. */
class VideoDecoder private constructor(private val context: AVCodecContext) : AutoCloseable {
    private val packet = av_packet_alloc()
    private val frame = av_frame_alloc()
    private var scaler: SwsContext? = null

    /** Hands every picture that comes out to [out], which has to close it. */
    fun decode(data: ByteArray, ptsUs: Long, out: (Picture) -> Unit) {
        // av_new_packet adds the padding that the decoders read beyond the end.
        if (av_new_packet(packet, data.size) < 0) throw DecodingFailed("Out of memory")
        packet.data().put(data, 0, data.size)
        packet.pts(ptsUs)
        try { decode(packet, out) } finally { av_packet_unref(packet) }
    }

    /** Null asks for the pictures that are still inside. */
    fun decode(p: AVPacket?, out: (Picture) -> Unit) {
        val sent = avcodec_send_packet(context, p)
        if (sent < 0 && sent != AVERROR_EAGAIN() && sent != AVERROR_EOF()) throw DecodingFailed("The decoder refused a picture ($sent)")
        while (avcodec_receive_frame(context, frame) >= 0) {
            val pts = if (frame.pts() != AV_NOPTS_VALUE) frame.pts() else frame.best_effort_timestamp()
            out(Picture(planar(frame), pts))
        }
    }

    fun flush() = avcodec_flush_buffers(context)

    private fun planar(f: AVFrame): AVFrame {
        val result = av_frame_alloc()
        if (f.format() == AV_PIX_FMT_YUV420P || f.format() == AV_PIX_FMT_YUVJ420P) {
            av_frame_move_ref(result, f)
            if (result.format() == AV_PIX_FMT_YUVJ420P) result.color_range(AVCOL_RANGE_JPEG)
            return result
        }
        result.width(f.width()).height(f.height()).format(AV_PIX_FMT_YUV420P)
        result.color_range(f.color_range()); result.colorspace(f.colorspace())
        if (av_frame_get_buffer(result, 0) < 0) throw DecodingFailed("Out of memory")
        scaler = sws_getCachedContext(scaler, f.width(), f.height(), f.format(), f.width(), f.height(), AV_PIX_FMT_YUV420P, SWS_BILINEAR, null, null, null as DoublePointer?)
            ?: throw DecodingFailed("This kind of picture cannot be shown")
        sws_scale(scaler, f.data(), f.linesize(), 0, f.height(), result.data(), result.linesize())
        av_frame_unref(f)
        return result
    }

    override fun close() {
        avcodec_free_context(context)
        av_packet_free(packet); av_frame_free(frame)
        scaler?.let { sws_freeContext(it) }
        scaler = null
    }

    companion object {
        init { av_log_set_level(AV_LOG_FATAL) }

        /** For live screens: every picture comes out as soon as it is complete. */
        fun live(codec: String): VideoDecoder {
            // Browsers without H.264, such as Chromium on Linux, send VP8.
            val decoder = avcodec_find_decoder(when (codec) { "h265" -> AV_CODEC_ID_HEVC; "vp8" -> AV_CODEC_ID_VP8; else -> AV_CODEC_ID_H264 }) ?: throw DecodingFailed("No decoder for $codec")
            val c = avcodec_alloc_context3(decoder)
            c.flags(c.flags() or AV_CODEC_FLAG_LOW_DELAY)
            c.thread_type(AVCodecContext.FF_THREAD_SLICE) // threads per picture would each add a picture of delay
            c.thread_count(Runtime.getRuntime().availableProcessors().coerceAtMost(8))
            if (avcodec_open2(c, decoder, null as AVDictionary?) < 0) { avcodec_free_context(c); throw DecodingFailed("The decoder did not start") }
            return VideoDecoder(c)
        }

        fun file(parameters: AVCodecParameters): VideoDecoder {
            val decoder = avcodec_find_decoder(parameters.codec_id()) ?: throw DecodingFailed("This kind of video cannot be played")
            val c = avcodec_alloc_context3(decoder)
            avcodec_parameters_to_context(c, parameters)
            c.thread_count(0)
            if (avcodec_open2(c, decoder, null as AVDictionary?) < 0) { avcodec_free_context(c); throw DecodingFailed("The decoder did not start") }
            return VideoDecoder(c)
        }
    }
}

/** AAC as Apple devices send it, to 16-bit stereo. */
class AacDecoder(lowDelay: Boolean) : AutoCloseable {
    private val context: AVCodecContext
    private val packet = av_packet_alloc()
    private val frame = av_frame_alloc()

    init {
        // AudioSpecificConfig for 44.1 kHz stereo: AAC-ELD with 480-sample frames, or AAC-LC.
        val config = if (lowDelay) byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0) else byteArrayOf(0x12, 0x10)
        val codec = avcodec_find_decoder(AV_CODEC_ID_AAC)
        context = avcodec_alloc_context3(codec)
        val extra = BytePointer(av_mallocz(config.size + AV_INPUT_BUFFER_PADDING_SIZE.toLong()))
        extra.put(config, 0, config.size)
        context.extradata(extra); context.extradata_size(config.size)
        context.sample_rate(44_100)
        av_channel_layout_default(context.ch_layout(), 2)
        if (avcodec_open2(context, codec, null as AVDictionary?) < 0) throw DecodingFailed("The sound decoder did not start")
    }

    fun decode(data: ByteArray): ByteArray? {
        if (av_new_packet(packet, data.size) < 0) return null
        packet.data().put(data, 0, data.size)
        val sent = avcodec_send_packet(context, packet)
        av_packet_unref(packet)
        if (sent < 0) return null
        var pcm: ByteArray? = null
        while (avcodec_receive_frame(context, frame) >= 0) {
            val n = frame.nb_samples()
            val left = FloatArray(n).also { org.bytedeco.javacpp.FloatPointer(frame.extended_data(0)).get(it) }
            val right = if (frame.ch_layout().nb_channels() > 1) FloatArray(n).also { org.bytedeco.javacpp.FloatPointer(frame.extended_data(1)).get(it) } else left
            val out = ByteArray(n * 4)
            for (i in 0 until n) { put(out, i * 4, left[i]); put(out, i * 4 + 2, right[i]) }
            pcm = if (pcm == null) out else pcm + out
            av_frame_unref(frame)
        }
        return pcm
    }

    private fun put(out: ByteArray, at: Int, v: Float) {
        val s = (v * 32767f).toInt().coerceIn(-32768, 32767)
        out[at] = s.toByte(); out[at + 1] = (s shr 8).toByte()
    }

    override fun close() { avcodec_free_context(context); av_packet_free(packet); av_frame_free(frame) }
}
