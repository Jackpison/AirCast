package com.aircast.desktop

import com.aircast.core.MediaControl
import com.aircast.core.MediaItemInfo
import com.aircast.core.MediaKind
import com.aircast.core.isWebLink
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVInputFormat
import org.bytedeco.ffmpeg.avformat.AVIOInterruptCB
import org.bytedeco.ffmpeg.avformat.AVStream
import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avutil.AVChannelLayout
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.global.avcodec.*
import org.bytedeco.ffmpeg.global.avformat.*
import org.bytedeco.ffmpeg.global.avutil.*
import org.bytedeco.ffmpeg.global.swresample.*
import org.bytedeco.ffmpeg.swresample.SwrContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.Pointer
import org.bytedeco.javacpp.PointerPointer
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/** Plays videos, music and photos that other devices send as a link. */
class MediaPlayer(private val onChange: () -> Unit) : MediaControl {
    @Volatile override var state = MediaControl.State.EMPTY; private set
    @Volatile var item: MediaItemInfo? = null; private set
    @Volatile var photo: BufferedImage? = null; private set
    @Volatile var error: String? = null; private set
    @Volatile var finished = false; private set
    @Volatile override var durationMs = 0L; private set
    /** Told when an item ends by itself. True when another one follows. */
    @Volatile var onEnded: (() -> Boolean)? = null
    @Volatile var onClosedHere: (() -> Unit)? = null

    override var volume = 100
        set(v) { field = v.coerceIn(0, 100); output?.setGain(field / 100f) }
    override var muted = false
        set(v) { field = v; output?.setMuted(v) }

    private val generation = AtomicInteger() // every load, seek and stop starts a new one, and older threads give up
    @Volatile private var anchorUs = 0L // when position zero was, or would have been, on show
    @Volatile private var heldMs = 0L // the position while nothing moves
    @Volatile private var output: AudioOutput? = null
    private val pictures = ConcurrentLinkedDeque<Picture>()

    override val positionMs get() = if (state == MediaControl.State.PLAYING) ((now() - anchorUs) / 1000).coerceIn(heldMs, if (durationMs > heldMs) durationMs else Long.MAX_VALUE) else heldMs
    val isActive get() = item != null

    /** The file of the item, when it was chosen on this computer. Other devices can only ever send links. */
    @Volatile private var file: File? = null

    override fun load(item: MediaItemInfo) = play(item, 0)

    /** Plays a file of this computer, for the person who sits at it. */
    fun open(f: File) { onClosedHere = null; start(Library.item(f), f, 0) }

    fun play(item: MediaItemInfo, startMs: Long) {
        if (isWebLink(item.url)) start(item, null, startMs)
    }

    private fun start(item: MediaItemInfo, file: File?, startMs: Long) {
        val id = halt()
        this.file = file
        this.item = item
        photo = null; error = null; finished = false; durationMs = item.durationMs
        set(MediaControl.State.LOADING, startMs)
        thread(id) { if (item.kind == MediaKind.IMAGE) picture(item, file, id) else read(item, file, startMs, id) }
    }

    override fun play() { if (state == MediaControl.State.PAUSED || state == MediaControl.State.STOPPED) seekTo(heldMs) }

    override fun pause() {
        if (state != MediaControl.State.PLAYING) return
        val at = positionMs
        halt()
        set(MediaControl.State.PAUSED, at)
    }

    override fun stop() { halt(); clear(); item = null; photo = null; set(MediaControl.State.EMPTY, 0) }

    override fun seekTo(ms: Long) {
        val i = item ?: return
        if (i.kind == MediaKind.IMAGE) return
        val id = halt()
        val f = file
        finished = false
        set(MediaControl.State.LOADING, ms)
        thread(id) { read(i, f, ms, id) }
    }

    /** The viewer closed it on this computer. */
    fun closeHere() { stop(); onClosedHere?.invoke() }

    fun next(nowUs: Long): Picture? {
        if (state != MediaControl.State.PLAYING) return null
        var due: Picture? = null
        while (true) {
            val p = pictures.peekFirst() ?: break
            if (p.showAtUs + anchorUs > nowUs) break
            pictures.pollFirst(); due?.close(); due = p
        }
        return due
    }

    private fun set(s: MediaControl.State, at: Long) { heldMs = at; state = s; onChange() }
    private fun now() = System.nanoTime() / 1000
    private fun halt(): Int { val id = generation.incrementAndGet(); output?.release(); output = null; clear(); return id }
    private fun clear() { while (true) (pictures.pollFirst() ?: break).close() }

    private fun thread(id: Int, block: () -> Unit) = Thread({
        try { block() } catch (e: Exception) {
            if (generation.get() == id) { error = (e as? DecodingFailed)?.message ?: "This could not be opened"; stop() }
        }
    }, "AirCast-media").apply { isDaemon = true; start() }

    private fun picture(item: MediaItemInfo, file: File?, id: Int) {
        val stream = file?.inputStream() ?: URI(item.url).toURL().openConnection().apply { connectTimeout = 10_000; readTimeout = 15_000 }.getInputStream()
        val data = stream.use { it.readNBytes(60_000_000) }
        val reader = ImageIO.getImageReaders(ImageIO.createImageInputStream(data.inputStream())).asSequence().firstOrNull() ?: throw DecodingFailed("This kind of photo cannot be shown")
        reader.input = ImageIO.createImageInputStream(data.inputStream())
        // A photo can claim to be enormous. It is read in steps, so that it never needs more than the screen can show.
        val step = (maxOf(reader.getWidth(0), reader.getHeight(0)) + 3839) / 3840
        val image = reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) })
        reader.dispose()
        if (generation.get() == id) { photo = image; set(MediaControl.State.PLAYING, 0) }
    }

    private fun read(item: MediaItemInfo, file: File?, startMs: Long, id: Int) {
        fun current() = generation.get() == id
        val context = avformat_alloc_context()
        // Lets a slow server be abandoned at once when something else is chosen.
        val interrupt = object : AVIOInterruptCB.Callback_Pointer() { override fun call(p: Pointer?) = if (current()) 0 else 1 }
        context.interrupt_callback(AVIOInterruptCB().callback(interrupt))
        val options = AVDictionary(null)
        // Links come from other devices: only the web may be opened, whatever a playlist inside says.
        av_dict_set(options, "protocol_whitelist", if (file != null) "file" else "http,https,tls,tcp,crypto,httpproxy,data", 0)
        av_dict_set(options, "rw_timeout", "15000000", 0)
        av_dict_set(options, "reconnect", "1", 0)
        av_dict_set(options, "user_agent", "AirCast", 0)
        val opened = avformat_open_input(context, if (file != null) "file:${file.path}" else item.url, null as AVInputFormat?, options)
        av_dict_free(options)
        if (opened < 0) throw DecodingFailed(if (file != null) "This file cannot be read" else "The server did not answer")
        var video: VideoDecoder? = null
        var sound: SoundTrack? = null
        val packet = av_packet_alloc()
        try {
            if (avformat_find_stream_info(context, null as PointerPointer<*>?) < 0) throw DecodingFailed("This file cannot be read")
            val v = best(context, AVMEDIA_TYPE_VIDEO); val a = best(context, AVMEDIA_TYPE_AUDIO)
            if (v == null && a == null) throw DecodingFailed("There is nothing to play in this file")
            if (v != null && v.disposition() and AV_DISPOSITION_ATTACHED_PIC == 0) video = VideoDecoder.file(v.codecpar())
            if (a != null) sound = runCatching { SoundTrack(a) }.getOrNull()
            if (context.duration() > 0) durationMs = context.duration() / 1000
            val base = if (context.start_time() != AV_NOPTS_VALUE) context.start_time() else 0L
            if (startMs > 0) av_seek_frame(context, -1, startMs * 1000 + base, AVSEEK_FLAG_BACKWARD)
            val out = if (sound != null) AudioOutput().also { it.setGain(volume / 100f); it.setMuted(muted); it.setFormat(AudioOutput.Coding.PCM, RATE, 2) } else null
            if (!current()) { out?.release(); return }
            output = out
            var started = false
            // Position zero lies far enough ahead for the first pictures to be ready.
            fun begin(atUs: Long) { if (!started) { started = true; anchorUs = now() + LEAD_US - atUs; set(MediaControl.State.PLAYING, atUs / 1000) } }
            fun late(atUs: Long) { val gap = now() - (anchorUs + atUs); if (gap > 700_000) anchorUs += gap + LEAD_US } // the network paused: wait with it
            while (current()) {
                val r = av_read_frame(context, packet)
                if (r < 0) break
                val stream = context.streams(packet.stream_index())
                try {
                    if (video != null && v != null && packet.stream_index() == v.index()) {
                        packet.pts(us(packet.pts(), stream, base)); packet.dts(us(packet.dts(), stream, base))
                        video.decode(packet) { p ->
                            if (!current() || p.showAtUs < startMs * 1000 - 40_000) { p.close(); return@decode } // up to the wanted position
                            begin(p.showAtUs); late(p.showAtUs)
                            pictures.addLast(p)
                        }
                        while (current() && pictures.size > 12 && (out == null || out.waiting > 12 || pictures.size > 90)) Thread.sleep(4)
                    } else if (sound != null && a != null && packet.stream_index() == a.index()) {
                        sound.decode(packet) { pts, pcm ->
                            val at = if (pts == AV_NOPTS_VALUE) return@decode else us(pts, stream, base)
                            if (at < startMs * 1000) return@decode
                            begin(at); if (video == null) late(at)
                            out!!.submit(pcm, anchorUs + at)
                        }
                        while (current() && out!!.waiting > 60 && (video == null || pictures.size > 4)) Thread.sleep(4)
                    }
                } finally { av_packet_unref(packet) }
            }
            video?.decode(null) { pictures.addLast(it) }
            while (current() && (pictures.isNotEmpty() || (out?.waiting ?: 0) > 0)) Thread.sleep(20)
            if (current()) { Thread.sleep(250); ended(id) }
        } finally {
            av_packet_free(packet)
            video?.close(); sound?.close()
            avformat_close_input(context)
            interrupt.close()
        }
    }

    private fun ended(id: Int) {
        if (generation.get() != id) return
        finished = true
        if (onEnded?.invoke() == true) return
        halt(); item = null
        set(MediaControl.State.STOPPED, 0)
    }

    private fun best(c: AVFormatContext, type: Int): AVStream? = av_find_best_stream(c, type, -1, -1, null as PointerPointer<*>?, 0).takeIf { it >= 0 }?.let { c.streams(it) }
    private fun us(t: Long, s: AVStream, base: Long) = if (t == AV_NOPTS_VALUE) t else av_rescale_q(t, s.time_base(), MICROSECONDS) - base

    /** Any sound to 48 kHz stereo. */
    private class SoundTrack(stream: AVStream) : AutoCloseable {
        private val context: AVCodecContext
        private val frame = av_frame_alloc()
        private val stereo = AVChannelLayout().also { av_channel_layout_default(it, 2) }
        private val resampler = SwrContext(null)

        init {
            val codec = avcodec_find_decoder(stream.codecpar().codec_id()) ?: throw DecodingFailed("This kind of sound cannot be played")
            context = avcodec_alloc_context3(codec)
            avcodec_parameters_to_context(context, stream.codecpar())
            if (avcodec_open2(context, codec, null as AVDictionary?) < 0) throw DecodingFailed("This kind of sound cannot be played")
        }

        fun decode(p: org.bytedeco.ffmpeg.avcodec.AVPacket, out: (Long, ByteArray) -> Unit) {
            if (avcodec_send_packet(context, p) < 0) return
            while (avcodec_receive_frame(context, frame) >= 0) {
                if (resampler.isNull) {
                    if (swr_alloc_set_opts2(resampler, stereo, AV_SAMPLE_FMT_S16, RATE, context.ch_layout(), context.sample_fmt(), context.sample_rate(), 0, null) < 0 || swr_init(resampler) < 0) throw DecodingFailed("This kind of sound cannot be played")
                }
                val room = swr_get_out_samples(resampler, frame.nb_samples())
                val memory = BytePointer(room * 4L)
                val n = swr_convert(resampler, PointerPointer<BytePointer>(1).put(memory), room, frame.extended_data(), frame.nb_samples())
                if (n > 0) out(frame.best_effort_timestamp(), ByteArray(n * 4).also { memory.get(it) })
                memory.close()
                av_frame_unref(frame)
            }
        }

        override fun close() { avcodec_free_context(context); av_frame_free(frame); if (!resampler.isNull) swr_free(resampler) }
    }

    private companion object {
        const val RATE = 48_000
        const val LEAD_US = 250_000L
        val MICROSECONDS = org.bytedeco.ffmpeg.avutil.AVRational().num(1).den(1_000_000)
    }
}
