package com.aircast.desktop

import com.aircast.core.Cast
import com.aircast.core.H264Order
import com.aircast.core.SyncClock
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.bytedeco.ffmpeg.global.avutil.av_frame_clone

/** One device that shows its screen here. */
class Screen(val name: String, val via: String, latencyMs: Int, private val askKeyFrame: () -> Unit, private val disconnect: () -> Unit, private val onEnd: (Screen) -> Unit) {
    private class Packet(val data: ByteArray, val key: Boolean, val showAtUs: Long, val format: Cast.VideoFormat?)

    private val clock = SyncClock(latencyMs * 1000L)
    private val soundClock = SyncClock(latencyMs * 1000L) // while no picture has set the pace yet
    private val packets = ArrayBlockingQueue<Packet>(2000)
    private val pictures = ConcurrentLinkedDeque<Picture>()
    private val sound = lazy { AudioOutput().also { it.setMuted(muted); it.setGain(gain); it.tap = recorder?.let { r -> r::sound } } }
    private val frames = AtomicInteger()
    private val bytes = AtomicLong()
    private var askedAt = 0L

    @Volatile var ended = false; private set
    @Volatile var muted = false; private set
    @Volatile private var gain = 1f
    @Volatile var width = 1920; private set
    @Volatile var height = 1080; private set
    /** Quarter turns clockwise. */
    @Volatile var turns = 0
    val aspect get() = if (turns % 2 == 0) width.toFloat() / height else height.toFloat() / width
    val hasSound get() = sound.isInitialized()

    private val thread = Thread(::decode, "AirCast-video").apply { isDaemon = true; start() }

    fun videoFormat(f: Cast.VideoFormat) { width = f.width; height = f.height; offer(Packet(ByteArray(0), false, 0, f)) }

    fun video(ptsUs: Long, key: Boolean, data: ByteArray) {
        if (ended) return
        bytes.addAndGet(data.size.toLong())
        offer(Packet(data, key, clock.target(ptsUs, System.nanoTime() / 1000), null))
    }

    private fun offer(p: Packet) {
        if (packets.offer(p)) return
        // Hopelessly behind: start again from a complete picture.
        packets.removeAll { it.format == null }
        packets.offer(p); lost = true
    }

    @Volatile private var lost = false

    // --- Recording ---

    @Volatile private var recorder: Recorder? = null
    private var latest: Picture? = null // to begin with, since a device whose screen stands still sends nothing new
    val recordingSince get() = recorder?.startedAt

    fun record(file: File, onDone: (File, String?) -> Unit) = synchronized(this) {
        if (ended || recorder != null) return
        val r = Recorder(file) { f, problem -> synchronized(this) { recorder = null; if (hasSound) sound.value.tap = null }; onDone(f, problem) }
        latest?.let { p -> av_frame_clone(p.frame)?.let { f -> Picture(f, System.nanoTime() / 1000).use(r::picture) } }
        recorder = r
        if (hasSound) sound.value.tap = r::sound
    }

    fun stopRecording() { recorder?.stop() }

    private fun keep(p: Picture) = synchronized(this) {
        recorder?.picture(p)
        latest?.close()
        latest = av_frame_clone(p.frame)?.let { Picture(it, p.showAtUs) }
    }

    fun soundFormat(coding: AudioOutput.Coding, rate: Int, channels: Int) { if (!ended) sound.value.setFormat(coding, rate, channels) }

    fun sound(ptsUs: Long, data: ByteArray) {
        if (ended || !hasSound) return
        bytes.addAndGet(data.size.toLong())
        val now = System.nanoTime() / 1000
        sound.value.submit(data, clock.follow(ptsUs, now) ?: soundClock.target(ptsUs, now))
    }

    fun flushSound() { if (hasSound) sound.value.flush() }
    fun setGain(g: Float) { gain = g; if (hasSound) sound.value.setGain(g) }
    fun mute(m: Boolean) { muted = m; if (hasSound) sound.value.setMuted(m) }

    private fun decode() {
        var decoder: VideoDecoder? = null
        var codec = ""
        var waiting = true // for a complete picture to start from
        try {
            while (!ended) {
                val p = packets.take()
                if (p.format != null) {
                    if (p.format.codec != codec) { decoder?.close(); codec = p.format.codec; decoder = VideoDecoder.live(codec); waiting = true }
                    continue
                }
                if (lost) { lost = false; waiting = true; decoder?.flush() }
                if (waiting && !p.key) { askAgain(); continue }
                waiting = false
                try {
                    (decoder ?: VideoDecoder.live("h264").also { decoder = it; codec = "h264" }).decode(if (codec == "h264") H264Order.promise(p.data) else p.data, p.showAtUs) { picture ->
                        width = picture.width; height = picture.height
                        frames.incrementAndGet()
                        keep(picture)
                        pictures.addLast(picture)
                        while (pictures.size > 8) pictures.pollFirst()?.close()
                    }
                } catch (e: DecodingFailed) { waiting = true; askAgain() }
            }
        } catch (_: InterruptedException) {
        } catch (e: DecodingFailed) {
            System.err.println("AirCast: ${e.message}")
            end()
        } finally {
            decoder?.close()
            while (true) (pictures.pollFirst() ?: break).close()
            synchronized(this) { latest?.close(); latest = null }
        }
    }

    private fun askAgain() {
        val now = System.nanoTime() / 1_000_000
        if (now - askedAt > 500) { askedAt = now; askKeyFrame() }
    }

    /** The newest picture that is due, or null when the one on show stays. The caller closes it. */
    fun next(nowUs: Long): Picture? {
        var due: Picture? = null
        while (true) {
            val p = pictures.peekFirst() ?: break
            if (p.showAtUs > nowUs) break
            pictures.pollFirst()
            due?.close()
            due = p
        }
        return due
    }

    /** Megabits and pictures since the last call. */
    fun stats() = bytes.getAndSet(0) * 8 / 1e6f to frames.getAndSet(0)

    /** Ends it from this side. */
    fun end() { if (!ended) { finished(); disconnect() } }

    /** The sender has gone. */
    fun finished() {
        // The person here and the network can both get here at the same moment.
        synchronized(this) { if (ended) return; ended = true }
        stopRecording()
        thread.interrupt()
        if (hasSound) sound.value.release()
        onEnd(this)
    }
}
