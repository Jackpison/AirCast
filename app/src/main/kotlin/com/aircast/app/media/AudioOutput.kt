package com.aircast.app.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Process
import android.util.Log
import com.aircast.core.AlacDecoder
import com.aircast.core.AudioSync
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Plays one live stream's sound in step with its picture. */
class AudioOutput {
    enum class Coding { PCM, ALAC, AAC_ELD, AAC_LC }

    private class Block(val data: ByteArray?, val playAtUs: Long, val format: Format?)
    private data class Format(val coding: Coding, val rate: Int, val channels: Int)

    /** Gets every decoded block as (time to play in µs, s16le PCM, rate, channels), for recording and relaying. */
    @Volatile var tap: ((Long, ByteArray, Int, Int) -> Unit)? = null

    private val queue = ArrayBlockingQueue<Block>(400)
    @Volatile private var running = true
    @Volatile private var gain = 1f
    @Volatile private var muted = false
    @Volatile private var flush = false

    private var wanted: Format? = null
    private var format: Format? = null // null while nothing is set up
    private var retryAt = 0L
    private var track: AudioTrack? = null
    private var decoder: MediaCodec? = null
    private var alac: AlacDecoder? = null
    private var sync = AudioSync()
    private var written = 0L // frames
    private var lastPlayed = 0L
    private var movedAt = 0L
    private var quietSince = 0L // 0 while sound arrives
    private val stamp = AudioTimestamp()

    // For the summary in the log.
    @Volatile private var arrived = 0 // counted by the one thread that delivers
    private var received = 0
    private var busyNs = 0L
    private var dropped = 0
    private var padded = 0

    private val thread = Thread(::run, "AirCast-audio").apply { start() }

    fun setFormat(coding: Coding, rate: Int, channels: Int) {
        val block = Block(null, 0, Format(coding, rate, channels))
        while (!queue.offer(block)) queue.poll()
    }

    /** When the queue is full, the sound is hopelessly late anyway. */
    fun submit(data: ByteArray, playAtUs: Long) { arrived++; queue.offer(Block(data, playAtUs, null)) }

    fun flush() { queue.removeAll { it.format == null }; flush = true }

    fun setGain(g: Float) { gain = g; applyVolume() }
    fun setMuted(m: Boolean) { muted = m; applyVolume() }
    private fun applyVolume() { runCatching { track?.setVolume(if (muted) 0f else gain) } }

    fun release() { running = false; thread.interrupt() }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            while (running) {
                val block = queue.poll(if (track == null) 500 else IDLE_POLL_MS, TimeUnit.MILLISECONDS)
                try {
                    // The decoder is left alone: flushed before its first output, it would forget its setup and stay silent.
                    if (flush) { flush = false; track?.let { it.pause(); it.flush(); start(it) } }
                    if (block == null) { track?.let(::idle); continue }
                    quietSince = 0
                    if (block.format != null) { wanted = block.format; retryAt = 0 }
                    if (wanted != format && System.nanoTime() >= retryAt) configure(wanted!!)
                    if (block.data != null) { received++; val t = System.nanoTime(); decode(block.data, block.playAtUs); busyNs += System.nanoTime() - t }
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Sound failed, trying again", e)
                    close()
                    retryAt = System.nanoTime() + RETRY_NS
                }
            }
        } catch (_: InterruptedException) {
        } finally {
            close()
        }
    }

    private fun configure(f: Format) {
        close()
        when (f.coding) {
            Coding.PCM -> {}
            Coding.ALAC -> alac = AlacDecoder()
            else -> decoder = createAacDecoder().apply {
                val media = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, f.rate, f.channels)
                // AudioSpecificConfig for 44.1 kHz stereo: AAC-ELD with 480-sample frames, or AAC-LC.
                val config = if (f.coding == Coding.AAC_ELD) byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0) else byteArrayOf(0x12, 0x10)
                media.setByteBuffer("csd-0", ByteBuffer.wrap(config))
                configure(media, null, null, 0)
                start()
            }
        }
        val channels = if (f.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minimum = AudioTrack.getMinBufferSize(f.rate, channels, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(f.rate).setChannelMask(channels)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(minimum * 2, f.rate * f.channels * 2 / 4)) // at least 250 ms
            .build()
        if (Build.VERSION.SDK_INT >= 31) track!!.setStartThresholdInFrames(f.rate / 50)
        format = f
        applyVolume()
        start(track!!)
        Log.i(TAG, "Playing ${f.coding} at ${f.rate} Hz with ${runCatching { decoder?.name }.getOrNull() ?: "no decoder"}")
    }

    /** Android's own decoder knows AAC-ELD, which iPhones use. The ones TV makers add often do not. */
    private fun createAacDecoder(): MediaCodec {
        val own = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { c ->
            !c.isEncoder && (c.name.startsWith("c2.android.") || c.name.startsWith("OMX.google.")) &&
                c.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_AUDIO_AAC, true) }
        }
        return own?.let { runCatching { MediaCodec.createByCodecName(it.name) }.getOrNull() }
            ?: MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    }

    private fun start(t: AudioTrack) {
        written = 0; lastPlayed = 0; movedAt = System.nanoTime() / 1000
        sync = AudioSync()
        t.play()
        fill(t)
    }

    /**
     * Android starts a track only once its buffer is full, and again after every pause in the sound. Waiting for real
     * sound to fill it would make that sound late, and late sound is dropped: it would never start. So silence fills it.
     */
    private fun fill(t: AudioTrack) {
        val silence = ByteArray(t.bufferSizeInFrames * t.channelCount * 2)
        val n = t.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
        if (n > 0) written += n / (t.channelCount * 2)
    }

    /** Keeps a little silence flowing between sounds. A track that ran dry would start the next sound late, and lose its beginning. */
    private fun idle(t: AudioTrack) {
        val now = System.nanoTime() / 1000
        if (quietSince == 0L) quietSince = now
        if (now - quietSince > IDLE_US) return
        val queued = (written - t.playbackHeadPosition.toLong()).toInt()
        if (queued >= t.sampleRate * IDLE_QUEUE_MS / 1000) return
        val silence = ByteArray(t.sampleRate * IDLE_POLL_MS.toInt() / 1000 * t.channelCount * 2)
        val n = t.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
        if (n > 0) written += n / (t.channelCount * 2)
    }

    private fun decode(data: ByteArray, playAtUs: Long) {
        val f = format ?: return
        when (f.coding) {
            Coding.PCM -> play(data, playAtUs)
            Coding.ALAC -> alac!!.decode(data)?.let { play(it, playAtUs) }
            else -> {
                val c = decoder ?: return
                try {
                    val i = c.dequeueInputBuffer(20_000)
                    if (i >= 0) {
                        val buffer = c.getInputBuffer(i)!!
                        val n = minOf(data.size, buffer.capacity())
                        buffer.put(data, 0, n)
                        c.queueInputBuffer(i, 0, n, playAtUs, 0)
                    }
                    val info = MediaCodec.BufferInfo()
                    while (true) {
                        val o = c.dequeueOutputBuffer(info, 0)
                        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
                        if (o < 0) break
                        val pcm = ByteArray(info.size)
                        c.getOutputBuffer(o)!!.apply { position(info.offset); get(pcm) }
                        c.releaseOutputBuffer(o, false)
                        if (pcm.isNotEmpty()) play(pcm, info.presentationTimeUs)
                    }
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "Audio decoder restarted", e)
                    configure(f)
                }
            }
        }
    }

    private fun play(pcm: ByteArray, playAtUs: Long) {
        val f = format ?: return
        val t = track ?: return
        tap?.invoke(playAtUs, pcm, f.rate, f.channels)
        val frame = f.channels * 2
        val now = System.nanoTime() / 1000
        val played = t.playbackHeadPosition.toLong()
        if (played != lastPlayed) { lastPlayed = played; movedAt = now }
        else if (now - movedAt > STALLED_US) { movedAt = now; fill(t) }
        val queued = (written - played).toInt().coerceAtLeast(0) * 1_000_000L / f.rate // the position wraps at 32 bits
        when (val action = sync.decide(heardAt(t, f.rate, now, queued), playAtUs, queued)) {
            AudioSync.Drop -> { dropped++; return }
            is AudioSync.Pad -> { padded++; write(t, ByteArray((action.us * f.rate / 1_000_000).toInt() * frame), frame) }
            AudioSync.Play -> {}
        }
        write(t, pcm, frame)
    }

    private fun write(t: AudioTrack, pcm: ByteArray, frame: Int) {
        val n = t.write(pcm, 0, pcm.size - pcm.size % frame)
        if (n > 0) written += n / frame
        else if (n < 0) format?.let(::configure) // output device changed
    }

    /** When a block written now would be heard, in System.nanoTime() microseconds. */
    private fun heardAt(t: AudioTrack, rate: Int, now: Long, queuedUs: Long): Long {
        if (t.getTimestamp(stamp) && stamp.framePosition > 0 && now - stamp.nanoTime / 1000 in 0..5_000_000) {
            return maxOf(now, stamp.nanoTime / 1000 + (written - stamp.framePosition) * 1_000_000 / rate)
        }
        return now + queuedUs + ASSUMED_OUTPUT_US
    }

    private fun close() {
        track?.let { t ->
            Log.i(TAG, "Ended. $arrived blocks arrived, $received decoded in ${busyNs / 1_000 / maxOf(1, received)} µs each, $dropped dropped as late, $padded pauses, ${runCatching { t.underrunCount }.getOrDefault(-1)} gaps in the output, ${written / t.sampleRate} s written")
            arrived = 0; received = 0; busyNs = 0; dropped = 0; padded = 0
        }
        track?.let { runCatching { it.release() } }
        track = null
        decoder?.let { runCatching { it.stop() }; runCatching { it.release() } }
        decoder = null
        alac = null
        format = null
    }

    private companion object {
        const val TAG = "AirCastAudio"
        const val ASSUMED_OUTPUT_US = 40_000L
        const val STALLED_US = 150_000L
        const val RETRY_NS = 1_000_000_000L
        const val IDLE_POLL_MS = 30L
        const val IDLE_QUEUE_MS = 60
        const val IDLE_US = 120_000_000L // then the TV may rest
    }
}
