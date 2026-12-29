package com.aircast.desktop

import com.aircast.core.AlacDecoder
import com.aircast.core.AudioSync
import org.lwjgl.openal.AL
import org.lwjgl.openal.AL10.*
import org.lwjgl.openal.AL11.AL_SAMPLE_OFFSET
import org.lwjgl.openal.ALC
import org.lwjgl.openal.ALC10.*
import org.lwjgl.system.MemoryUtil
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Plays one stream's sound in step with its picture. */
class AudioOutput {
    enum class Coding { PCM, ALAC, AAC_ELD, AAC_LC }

    private data class Format(val coding: Coding, val rate: Int, val channels: Int)
    private class Block(val data: ByteArray?, val playAtUs: Long, val format: Format?)

    private val queue = ArrayBlockingQueue<Block>(400)
    @Volatile private var running = true
    @Volatile private var gain = 1f
    @Volatile private var muted = false
    @Volatile private var flush = false
    /** Also gets the sound, as 16-bit samples with their rate, channels and time. For recordings. */
    @Volatile var tap: ((ByteArray, Int, Int, Long) -> Unit)? = null

    private var format: Format? = null
    private var aac: AacDecoder? = null
    private var alac: AlacDecoder? = null
    private var sync = AudioSync()
    private var source = 0
    private val inUse = ArrayDeque<Int>() // frames in each queued buffer

    /** How long the sound that waits here would play. For pacing files. */
    val waiting get() = queue.size

    private val thread = Thread(::run, "AirCast-audio").apply { isDaemon = true; priority = Thread.MAX_PRIORITY; start() }

    fun setFormat(coding: Coding, rate: Int, channels: Int) {
        val block = Block(null, 0, Format(coding, rate, channels))
        while (!queue.offer(block)) queue.poll()
    }

    fun submit(data: ByteArray, playAtUs: Long) { queue.offer(Block(data, playAtUs, null)) }
    fun flush() { queue.removeAll { it.format == null }; flush = true }
    fun setGain(g: Float) { gain = g }
    fun setMuted(m: Boolean) { muted = m }
    fun release() { running = false; thread.interrupt() }

    /** Without speakers, the sound still passes at its pace, because films wait for it. */
    private fun silently() {
        try {
            while (running) {
                val b = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                b.format?.let(::prepare)
                if (b.data != null && tap != null) decoded(b)
                val wait = b.playAtUs / 1000 - System.nanoTime() / 1_000_000
                if (b.data != null && wait in 1..2_000) Thread.sleep(wait)
            }
        } catch (_: InterruptedException) {
        } finally { aac?.close() }
    }

    private fun decoded(b: Block) = runCatching { decode(b.data!!) }.getOrNull()?.also { pcm -> format?.let { tap?.invoke(pcm, it.rate, it.channels, b.playAtUs) } }

    private fun run() {
        if (!Device.open()) return silently()
        source = alGenSources()
        try {
            while (running) {
                val b = queue.poll(200, TimeUnit.MILLISECONDS)
                if (flush) { flush = false; alSourceStop(source); recycle(); sync = AudioSync() }
                alSourcef(source, AL_GAIN, if (muted) 0f else gain)
                if (b == null) continue
                b.format?.let(::configure)
                if (b.data != null) decoded(b)?.let { play(it, b.playAtUs) }
            }
        } catch (_: InterruptedException) {
        } finally {
            alSourceStop(source); recycle(); alDeleteSources(source)
            aac?.close()
        }
    }

    private fun configure(f: Format) {
        if (f == format) return
        prepare(f)
        alSourceStop(source); recycle()
        sync = AudioSync()
    }

    private fun prepare(f: Format) {
        if (f == format) return
        aac?.close(); aac = null; alac = null
        when (f.coding) { Coding.AAC_ELD -> aac = AacDecoder(true); Coding.AAC_LC -> aac = AacDecoder(false); Coding.ALAC -> alac = AlacDecoder(); Coding.PCM -> Unit }
        format = f
    }

    private fun decode(data: ByteArray) = when (format?.coding) { null -> null; Coding.PCM -> data; Coding.ALAC -> alac!!.decode(data); else -> aac!!.decode(data) }

    private fun play(pcm: ByteArray, playAtUs: Long) {
        val f = format!!
        recycle()
        while (inUse.size > 60 && running) { Thread.sleep(5); recycle() } // never let the sound pile up
        val playing = alGetSourcei(source, AL_SOURCE_STATE) == AL_PLAYING
        val queued = if (!playing) 0L else (inUse.sum() - alGetSourcei(source, AL_SAMPLE_OFFSET)).coerceAtLeast(0) * 1_000_000L / f.rate
        val frame = f.channels * 2
        when (val a = sync.decide(System.nanoTime() / 1000 + queued + OUTPUT_US, playAtUs, queued)) {
            AudioSync.Drop -> return
            is AudioSync.Pad -> append(ByteArray((a.us * f.rate / 1_000_000).toInt() * frame), f)
            AudioSync.Play -> if (!playing) append(ByteArray(f.rate / 50 * frame), f) // a cushion of 20 ms against gaps
        }
        append(pcm, f)
        if (alGetSourcei(source, AL_SOURCE_STATE) != AL_PLAYING) alSourcePlay(source)
    }

    private fun append(pcm: ByteArray, f: Format) {
        val n = pcm.size - pcm.size % (f.channels * 2)
        if (n == 0) return
        val memory: ByteBuffer = MemoryUtil.memAlloc(n).put(pcm, 0, n).flip()
        val buffer = alGenBuffers()
        alBufferData(buffer, if (f.channels == 1) AL_FORMAT_MONO16 else AL_FORMAT_STEREO16, memory, f.rate)
        MemoryUtil.memFree(memory)
        alSourceQueueBuffers(source, buffer)
        inUse.addLast(n / (f.channels * 2))
    }

    private fun recycle() {
        repeat(alGetSourcei(source, AL_BUFFERS_PROCESSED)) { alDeleteBuffers(alSourceUnqueueBuffers(source)); inUse.removeFirstOrNull() }
    }

    private object Device {
        private var tried = false
        private var ready = false

        @Synchronized fun open(): Boolean {
            if (tried) return ready
            tried = true
            val device = alcOpenDevice(null as ByteBuffer?)
            if (device == 0L) { System.err.println("AirCast: no sound output was found"); return false }
            val context = alcCreateContext(device, null as java.nio.IntBuffer?)
            alcMakeContextCurrent(context)
            AL.createCapabilities(ALC.createCapabilities(device))
            ready = true
            return true
        }
    }

    private companion object { const val OUTPUT_US = 25_000L }
}
