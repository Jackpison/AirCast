package com.aircast.app.media

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** Writes pictures from a [SurfaceEncoder] and PCM sound into an MP4 file. */
class Recorder(private val file: File, private val onFailed: (String) -> Unit) : SurfaceEncoder.Listener {
    private val temporary = File(file.parentFile, file.name + ".part")
    private val muxer = MediaMuxer(temporary.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private val work = Executors.newSingleThreadExecutor { Thread(it, "AirCast-recorder") }

    // Everything below is only touched on [work].
    private var audio: MediaCodec? = null
    private var videoTrack = -1
    private var audioTrack = -1
    private var started = false
    private var finished = false
    private var startUs = -1L
    private var lastVideoUs = -1L
    private var lastAudioUs = -1L
    private var pcmEndUs = 0L

    val startedAt = System.currentTimeMillis()

    init {
        // The sound track is fixed at 48 kHz stereo; anything else is converted on the way in.
        work.execute {
            audio = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 2).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 160_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            encode(ByteArray(4096), 0) // silence, so the track exists even when the sender is quiet
        }
    }

    private fun run(block: () -> Unit) {
        runCatching { work.execute { if (!finished) try { block() } catch (e: Exception) { fail(e) } } }
    }

    private fun fail(e: Exception) {
        Log.e("AirCastRecorder", "Recording failed", e)
        finished = true
        close()
        onFailed("Recording stopped: ${if (file.parentFile!!.usableSpace < 50_000_000) "storage is full" else "the recorder failed"}")
    }

    override fun onFormat(format: MediaFormat) = run {
        if (videoTrack < 0) { videoTrack = muxer.addTrack(format); startIfReady() }
    }

    override fun onPicture(data: ByteArray, ptsUs: Long, key: Boolean, config: ByteArray) = run {
        drainAudio()
        if (!started) return@run
        if (startUs < 0) { if (!key) return@run; startUs = ptsUs }
        val t = maxOf(ptsUs - startUs, lastVideoUs + 1)
        lastVideoUs = t
        val info = MediaCodec.BufferInfo().apply { set(0, data.size, t, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0) }
        muxer.writeSampleData(videoTrack, ByteBuffer.wrap(data), info)
    }

    override fun onFailed(message: String) = run { throw IllegalStateException(message) }

    /** [atUs] is on the same System.nanoTime() clock as the picture timestamps. */
    fun sound(atUs: Long, pcm: ByteArray, rate: Int, channels: Int) = run {
        if (startUs < 0) return@run
        val converted = toStereo48k(pcm, rate, channels)
        val t = atUs - startUs
        if (t < 0) return@run
        // Fill gaps, and keep the sound continuous across small timestamp jitter.
        val gap = t - pcmEndUs
        if (gap > 80_000) {
            var left = (gap * RATE / 1_000_000).toInt() * 4
            while (left > 0) { val n = minOf(left, 16_384); encode(ByteArray(n), pcmEndUs); left -= n }
        } else if (gap < -200_000) return@run
        encode(converted, pcmEndUs)
        drainAudio()
    }

    private fun toStereo48k(pcm: ByteArray, rate: Int, channels: Int): ByteArray {
        if (rate == RATE && channels == 2) return pcm
        val frame = channels * 2
        val frames = pcm.size / frame
        if (frames == 0) return ByteArray(0)
        fun sample(f: Int, c: Int): Int { val i = f.coerceAtMost(frames - 1) * frame + (if (channels == 2) c else 0) * 2
            return (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8) }
        val outFrames = (frames.toLong() * RATE / rate).toInt()
        val out = ByteArray(outFrames * 4)
        for (n in 0 until outFrames) {
            val at = n.toLong() * rate
            val i = (at / RATE).toInt()
            val part = (at % RATE).toInt()
            for (c in 0..1) {
                val a = sample(i, c)
                val v = a + ((sample(i + 1, c) - a).toLong() * part / RATE).toInt()
                out[n * 4 + c * 2] = v.toByte(); out[n * 4 + c * 2 + 1] = (v shr 8).toByte()
            }
        }
        return out
    }

    private fun encode(pcm: ByteArray, atUs: Long) {
        val c = audio ?: return
        var at = 0
        while (at < pcm.size) {
            val i = c.dequeueInputBuffer(50_000)
            if (i < 0) { drainAudio(); continue }
            val b = c.getInputBuffer(i)!!
            val n = minOf(b.capacity() / 4 * 4, pcm.size - at)
            b.put(pcm, at, n)
            c.queueInputBuffer(i, 0, n, atUs + at / 4 * 1_000_000L / RATE, 0)
            at += n
        }
        pcmEndUs = atUs + pcm.size / 4 * 1_000_000L / RATE
        if (startUs < 0) pcmEndUs = 0
    }

    private fun drainAudio() {
        val c = audio ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val i = c.dequeueOutputBuffer(info, 0)
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (audioTrack < 0) { audioTrack = muxer.addTrack(c.outputFormat); startIfReady() }
                continue
            }
            if (i < 0) return
            if (started && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                info.presentationTimeUs = maxOf(info.presentationTimeUs, lastAudioUs + 1)
                lastAudioUs = info.presentationTimeUs
                muxer.writeSampleData(audioTrack, c.getOutputBuffer(i)!!, info)
            }
            c.releaseOutputBuffer(i, false)
        }
    }

    private fun startIfReady() { if (!started && videoTrack >= 0 && audioTrack >= 0) { muxer.start(); started = true } }

    /** Finishes the file; [done] gets it, or null if nothing usable was recorded. */
    fun finish(done: (File?) -> Unit) {
        runCatching {
            work.execute {
                val usable = !finished && started && lastVideoUs > 0
                if (!finished) { finished = true; runCatching { drainAudio() }; close(usable) }
                done(file.takeIf { usable && it.exists() })
            }
            work.shutdown()
        }
    }

    private fun close(keep: Boolean = false) {
        audio?.let { runCatching { it.stop() }; it.release() }
        audio = null
        val ok = runCatching { if (started) muxer.stop() }.isSuccess
        runCatching { muxer.release() }
        if (!(keep && ok && temporary.renameTo(file))) temporary.delete()
    }

    private companion object { const val RATE = 48_000 }
}
