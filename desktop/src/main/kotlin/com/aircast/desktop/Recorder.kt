package com.aircast.desktop

import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVIOContext
import org.bytedeco.ffmpeg.avformat.AVOutputFormat
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.avutil.AVAudioFifo
import org.bytedeco.ffmpeg.avutil.AVChannelLayout
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avformat.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swresample.*
import org.bytedeco.ffmpeg.global.swscale.*
import org.bytedeco.ffmpeg.swresample.SwrContext
import org.bytedeco.ffmpeg.swscale.SwsContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.DoublePointer
import org.bytedeco.javacpp.Pointer
import org.bytedeco.javacpp.PointerPointer
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Writes one device's screen and sound into an MP4 file. Pictures are encoded again, because a phone that turns or
 * changes its resolution would otherwise leave a file that most players cannot show.
 */
class Recorder(val file: File, private val onDone: (File, String?) -> Unit) {
    private class Sound(val pcm: ByteArray, val rate: Int, val channels: Int, val atUs: Long)

    private val queue = ArrayBlockingQueue<Any>(300)
    private val temporary = File(file.path + ".part")
    @Volatile private var running = true
    val startedAt = System.currentTimeMillis()
    private val thread = Thread(::run, "AirCast-recorder").apply { start() } // not a daemon: closing the app first finishes the file

    /** Leaves the picture itself to the caller. A slow computer skips pictures instead of falling behind. */
    fun picture(p: Picture) {
        if (!running) return
        val copy = Picture(av_frame_clone(p.frame) ?: return, p.showAtUs)
        if (queue.size > 60 || !queue.offer(copy)) copy.close()
    }

    /** 16-bit sound, on the same clock as the pictures. */
    fun sound(pcm: ByteArray, rate: Int, channels: Int, atUs: Long) { if (running) queue.offer(Sound(pcm, rate, channels, atUs)) }

    fun stop() { running = false }
    fun await(ms: Long) = thread.join(ms)

    private fun run() {
        var film: Film? = null
        var problem: String? = null
        try {
            while (running || queue.isNotEmpty()) when (val next = queue.poll(100, TimeUnit.MILLISECONDS)) {
                is Picture -> next.use { (film ?: Film(temporary, it).also { f -> film = f }).picture(it) }
                is Sound -> film?.sound(next.pcm, next.rate, next.channels, next.atUs)
            }
            film?.finish() ?: throw DecodingFailed("There was no picture to record")
        } catch (e: Exception) {
            problem = if ((file.parentFile?.usableSpace ?: 0) < 50_000_000) "The disk is full" else e.message ?: "The recorder failed"
        } finally {
            running = false
            while (true) ((queue.poll() ?: break) as? Picture)?.close()
            film?.close()
        }
        if (problem == null && !temporary.renameTo(file)) problem = "The recording could not be saved"
        if (problem != null) temporary.delete()
        onDone(file, problem)
    }

    /** The file and its two encoders. */
    private class Film(target: File, first: Picture) : AutoCloseable {
        private val width: Int
        private val height: Int
        private val startUs = first.showAtUs
        private val output = AVFormatContext(null)
        private val packet = av_packet_alloc()
        private val video: AVCodecContext
        private val audio: AVCodecContext
        private val videoStream: AVStream
        private val audioStream: AVStream
        private var scaler: SwsContext? = null
        private var resampler = SwrContext(null)
        private var resamplerFor = 0 to 0
        private val fifo: AVAudioFifo
        private var lastPts = -1L
        private var samplesIn = 0L
        private var samplesOut = 0L

        init {
            val k = minOf(1.0, 1920.0 / maxOf(first.width, first.height), 1080.0 / minOf(first.width, first.height))
            width = (first.width * k).toInt() and 1.inv(); height = (first.height * k).toInt() and 1.inv()
            ok(avformat_alloc_output_context2(output, null as AVOutputFormat?, "mp4", target.path))
            val v = avcodec_find_encoder_by_name("libopenh264") ?: throw DecodingFailed("This computer cannot record video")
            video = avcodec_alloc_context3(v).width(width).height(height).pix_fmt(AV_PIX_FMT_YUV420P)
                .time_base(av_make_q(1, 90_000)).framerate(av_make_q(60, 1)).gop_size(120).bit_rate(width * height * 4L)
                .thread_count(Runtime.getRuntime().availableProcessors().coerceAtMost(4))
                .color_range(first.frame.color_range()).colorspace(first.frame.colorspace())
            audio = avcodec_alloc_context3(avcodec_find_encoder(AV_CODEC_ID_AAC)).sample_fmt(AV_SAMPLE_FMT_FLTP).sample_rate(RATE)
                .time_base(av_make_q(1, RATE)).bit_rate(160_000)
            av_channel_layout_default(audio.ch_layout(), 2)
            for (c in listOf(video, audio)) { c.flags(c.flags() or AV_CODEC_FLAG_GLOBAL_HEADER); ok(avcodec_open2(c, null, null as AVDictionary?)) }
            videoStream = stream(video); audioStream = stream(audio)
            fifo = av_audio_fifo_alloc(AV_SAMPLE_FMT_FLTP, 2, RATE)
            val io = AVIOContext(null)
            ok(avio_open(io, target.path, AVIO_FLAG_WRITE))
            output.pb(io)
            ok(avformat_write_header(output, null as AVDictionary?))
        }

        private fun ok(result: Int) { if (result < 0) throw DecodingFailed("The recorder failed ($result)") }
        private fun stream(c: AVCodecContext) = avformat_new_stream(output, null).also { ok(avcodec_parameters_from_context(it.codecpar(), c)); it.time_base(c.time_base()) }

        fun picture(p: Picture) {
            val pts = maxOf((p.showAtUs - startUs) * 9 / 100, lastPts + 1)
            // Without sound the track is filled with silence, but late sound still gets a second to arrive.
            silence((p.showAtUs - startUs - 1_000_000) * RATE / 1_000_000)
            val same = p.width == width && p.height == height
            val frame = if (same) p.frame else fitted(p)
            try {
                frame.pts(pts); frame.pict_type(AV_PICTURE_TYPE_NONE)
                encode(video, frame, videoStream)
                lastPts = pts
            } finally { if (!same) av_frame_free(frame) }
        }

        /** The picture as large as it fits, on black. */
        private fun fitted(p: Picture): AVFrame {
            val out = blank(av_frame_alloc().width(width).height(height).format(AV_PIX_FMT_YUV420P))
            out.color_range(p.frame.color_range()); out.colorspace(p.frame.colorspace())
            for (i in 0..2) Pointer.memset(out.data(i), if (i == 0) 16 else 128, out.linesize(i).toLong() * if (i == 0) height else height / 2)
            val k = minOf(width.toDouble() / p.width, height.toDouble() / p.height)
            val w = (p.width * k).toInt().coerceAtLeast(2) and 1.inv(); val h = (p.height * k).toInt().coerceAtLeast(2) and 1.inv()
            val x = (width - w) / 4 * 2; val y = (height - h) / 4 * 2
            scaler = sws_getCachedContext(scaler, p.width, p.height, AV_PIX_FMT_YUV420P, w, h, AV_PIX_FMT_YUV420P, SWS_BILINEAR, null, null, null as DoublePointer?) ?: throw DecodingFailed("The recorder failed")
            val planes = PointerPointer<BytePointer>(4L)
            for (i in 0..2) planes.put(i.toLong(), out.data(i).getPointer(if (i == 0) x + y.toLong() * out.linesize(0) else x / 2 + y / 2L * out.linesize(i)))
            planes.put(3, null as Pointer?)
            sws_scale(scaler, p.frame.data(), p.frame.linesize(), 0, p.height, planes, out.linesize())
            planes.close()
            return out
        }

        private fun blank(f: AVFrame) = f.also { ok(av_frame_get_buffer(it, 0)) }
        private fun soundFrame(samples: Int) = blank(av_frame_alloc().nb_samples(samples).format(AV_SAMPLE_FMT_FLTP).sample_rate(RATE).also { av_channel_layout_default(it.ch_layout(), 2) })

        fun sound(pcm: ByteArray, rate: Int, channels: Int, atUs: Long) {
            val at = (atUs - startUs) * RATE / 1_000_000
            if (at < 0 || at < samplesIn - DRIFT) return // from before the start, or already filled
            if (at > samplesIn + DRIFT) silence(at)
            if (resamplerFor != rate to channels) {
                if (!resampler.isNull) swr_free(resampler)
                val from = AVChannelLayout(); av_channel_layout_default(from, channels)
                resampler = SwrContext(null)
                ok(swr_alloc_set_opts2(resampler, audio.ch_layout(), AV_SAMPLE_FMT_FLTP, RATE, from, AV_SAMPLE_FMT_S16, rate, 0, null)); ok(swr_init(resampler))
                resamplerFor = rate to channels
            }
            val samples = pcm.size / (channels * 2)
            val memory = BytePointer(pcm.size.toLong()).put(pcm, 0, pcm.size)
            val f = soundFrame(swr_get_out_samples(resampler, samples).coerceAtLeast(1))
            try {
                val n = swr_convert(resampler, f.extended_data(), f.nb_samples(), PointerPointer<BytePointer>(1L).put(memory), samples)
                ok(n); write(f, n)
            } finally { av_frame_free(f); memory.close() }
        }

        private fun silence(until: Long) {
            while (samplesIn < until) {
                val n = (until - samplesIn).coerceAtMost(RATE.toLong()).toInt()
                val f = soundFrame(n)
                av_samples_set_silence(f.extended_data(), 0, n, 2, AV_SAMPLE_FMT_FLTP)
                try { write(f, n) } finally { av_frame_free(f) }
            }
        }

        private fun write(f: AVFrame, n: Int) {
            ok(av_audio_fifo_write(fifo, PointerPointer<Pointer>(f.extended_data()), n))
            samplesIn += n
            encodeSound(audio.frame_size())
        }

        private fun encodeSound(atLeast: Int) {
            while (av_audio_fifo_size(fifo) >= atLeast) {
                val n = minOf(av_audio_fifo_size(fifo), audio.frame_size())
                if (n == 0) return
                val f = soundFrame(n)
                try {
                    ok(av_audio_fifo_read(fifo, PointerPointer<Pointer>(f.extended_data()), n))
                    f.pts(samplesOut); samplesOut += n
                    encode(audio, f, audioStream)
                } finally { av_frame_free(f) }
            }
        }

        private fun encode(c: AVCodecContext, f: AVFrame?, s: AVStream) {
            ok(avcodec_send_frame(c, f))
            while (avcodec_receive_packet(c, packet) >= 0) {
                av_packet_rescale_ts(packet, c.time_base(), s.time_base())
                packet.stream_index(s.index())
                ok(av_interleaved_write_frame(output, packet))
            }
        }

        fun finish() {
            silence(lastPts * RATE / 90_000)
            encodeSound(1)
            encode(video, null, videoStream); encode(audio, null, audioStream)
            ok(av_write_trailer(output))
        }

        override fun close() {
            avcodec_free_context(video); avcodec_free_context(audio); av_packet_free(packet); av_audio_fifo_free(fifo)
            if (!resampler.isNull) swr_free(resampler)
            scaler?.let { sws_freeContext(it) }
            avio_closep(output.pb()); avformat_free_context(output)
        }
    }

    private companion object { const val RATE = 48_000; const val DRIFT = RATE / 20 }
}
