package com.aircast.app.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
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

    private var format: Format? = null
    private var track: AudioTrack? = null
    private var decoder: MediaCodec? = null
    private var alac: AlacDecoder? = null
    private var written = 0L // frames
    private val stamp = AudioTimestamp()

    private val thread = Thread(::run, "AirCast-audio").apply { start() }

    fun setFormat(coding: Coding, rate: Int, channels: Int) { queue.offer(Block(null, 0, Format(coding, rate, channels))) }

    fun submit(data: ByteArray, playAtUs: Long) {
        // When full, the sound is hopelessly late anyway.
        if (!queue.offer(Block(data, playAtUs, null))) queue.poll()
    }

    fun flush() { queue.removeAll { it.format == null }; flush = true }

    fun setGain(g: Float) { gain = g; applyVolume() }
    fun setMuted(m: Boolean) { muted = m; applyVolume() }
    private fun applyVolume() { runCatching { track?.setVolume(if (muted) 0f else gain) } }

    fun release() { running = false; thread.interrupt() }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            while (running) {
                val block = queue.poll(500, TimeUnit.MILLISECONDS)
                if (flush) { flush = false; runCatching { track?.pause(); track?.flush(); written = 0; track?.play(); decoder?.flush() } }
                if (block == null) continue
                if (block.format != null) configure(block.format) else decode(block.data!!, block.playAtUs)
            }
        } catch (_: InterruptedException) {
        } catch (e: Exception) {
            Log.e(TAG, "Audio stopped", e)
        } finally {
            close()
        }
    }

    private fun configure(f: Format) {
        if (f == format) return
        close()
        format = f
        when (f.coding) {
            Coding.PCM -> {}
            Coding.ALAC -> alac = AlacDecoder()
            else -> decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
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
        written = 0
        applyVolume()
        track!!.play()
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
                    format = null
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
        when (val action = AudioSync.decide(heardAt(t, f.rate), playAtUs)) {
            AudioSync.Drop -> return
            is AudioSync.Pad -> write(t, ByteArray((action.us * f.rate / 1_000_000).toInt() * frame), frame)
            AudioSync.Play -> {}
        }
        write(t, pcm, frame)
    }

    private fun write(t: AudioTrack, pcm: ByteArray, frame: Int) {
        val n = t.write(pcm, 0, pcm.size - pcm.size % frame)
        if (n > 0) written += n / frame
        else if (n < 0) { val f = format; format = null; if (f != null) configure(f) } // output device changed
    }

    /** When a block written now would be heard, in System.nanoTime() microseconds. */
    private fun heardAt(t: AudioTrack, rate: Int): Long {
        val now = System.nanoTime() / 1000
        if (t.getTimestamp(stamp) && stamp.framePosition > 0 && now - stamp.nanoTime / 1000 in 0..5_000_000) {
            return maxOf(now, stamp.nanoTime / 1000 + (written - stamp.framePosition) * 1_000_000 / rate)
        }
        val played = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        return now + (written - played).coerceAtLeast(0) * 1_000_000 / rate + ASSUMED_OUTPUT_US
    }

    private fun close() {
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
    }
}
