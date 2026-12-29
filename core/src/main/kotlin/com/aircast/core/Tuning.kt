package com.aircast.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Lines sender timestamps up with the local clock. The packet that travelled fastest defines the
 * offset, so network jitter does not move the picture, while slow clock drift is still followed.
 */
class SyncClock(latencyUs: Long) {
    @Volatile var latencyUs = latencyUs
    private var offset = Long.MAX_VALUE
    private var windowMin = Long.MAX_VALUE
    private var windowStart = 0L

    /** Local time at which the sample stamped [ptsUs], arriving at [nowUs], should be presented. */
    @Synchronized fun target(ptsUs: Long, nowUs: Long): Long {
        val d = nowUs - ptsUs
        if (offset == Long.MAX_VALUE || abs(d - offset) > RESET_US) {
            offset = d; windowMin = d; windowStart = nowUs
        }
        offset = min(offset, d)
        windowMin = min(windowMin, d)
        if (nowUs - windowStart > WINDOW_US) {
            offset = windowMin; windowMin = d; windowStart = nowUs
        }
        return ptsUs + offset + latencyUs
    }

    /**
     * The same for a sample that must not move the clock. iPhones send sound a quarter of a second before
     * it is due, so learning from it would put the sound ahead of the picture. Null without a usable clock.
     */
    @Synchronized fun follow(ptsUs: Long, nowUs: Long): Long? =
        if (offset == Long.MAX_VALUE || abs(nowUs - ptsUs - offset) > RESET_US) null else ptsUs + offset + latencyUs

    @Synchronized fun reset() { offset = Long.MAX_VALUE }

    private companion object {
        const val WINDOW_US = 10_000_000L
        const val RESET_US = 3_000_000L
    }
}

/** Decides what to do with each block of sound, to keep it with the picture without ever silencing it. */
class AudioSync {
    private var catchingUp = false

    sealed interface Action
    data object Play : Action
    data object Drop : Action
    data class Pad(val us: Long) : Action

    /**
     * [playAtUs] is when the block would be heard if queued now, and [targetUs] when it should be.
     * Dropping only helps while much is queued ([queuedUs]): a TV that is slow by itself plays late, not never.
     */
    fun decide(playAtUs: Long, targetUs: Long, queuedUs: Long): Action {
        val late = playAtUs - targetUs
        catchingUp = if (catchingUp) late > 20_000 && queuedUs > 60_000 else late > 120_000 && queuedUs > 160_000
        return when {
            catchingUp -> Drop
            late < -60_000 -> Pad(min(-late, 500_000))
            else -> Play
        }
    }
}

/** Picks an encoder bitrate from how much is waiting to be sent. */
class AdaptiveBitrate(private val min: Int, private val max: Int, start: Int) {
    var bitrate = start.coerceIn(min, max)
        private set
    private var calm = 0

    /** Call about twice a second. Returns the new bitrate when it should change. */
    fun update(queuedBytes: Long): Int? {
        val delayMs = queuedBytes * 8000 / bitrate
        val next = when {
            delayMs > 250 -> { calm = 0; max(min, bitrate * 7 / 10) }
            delayMs > 80 -> { calm = 0; bitrate }
            ++calm >= 6 -> { calm = 0; min(max, bitrate * 115 / 100) }
            else -> bitrate
        }
        return if (next != bitrate) next.also { bitrate = it } else null
    }
}

data class Tile(val x: Int, val y: Int, val width: Int, val height: Int)

/** Arranges up to four screens so that their pictures are as large as possible. */
object ScreenLayout {
    fun arrange(count: Int, aspects: List<Float>, width: Int, height: Int): List<Tile> {
        if (count <= 0) return emptyList()
        if (count == 1) return listOf(Tile(0, 0, width, height))
        val candidates = ArrayList<List<Tile>>()
        candidates += rows(List(count) { aspects[it] }, width, height)
        if (count == 3) {
            val side = width * 2 / 3
            candidates += listOf(Tile(0, 0, side, height), Tile(side, 0, width - side, height / 2),
                Tile(side, height / 2, width - side, height - height / 2))
        }
        if (count >= 3) candidates += List(count) {
            Tile(it % 2 * (width / 2), it / 2 * (height / 2), width / 2, height / 2)
        }
        candidates += List(count) { Tile(0, height * it / count, width, height * (it + 1) / count - height * it / count) }
        return candidates.maxBy { tiles -> tiles.withIndex().sumOf { (i, t) -> visible(t, aspects[i]) } }
    }

    /** Side by side, each column as wide as its picture deserves: phones get narrow ones. */
    private fun rows(aspects: List<Float>, width: Int, height: Int): List<Tile> {
        val total = aspects.sum()
        var x = 0
        return aspects.mapIndexed { i, a ->
            val w = if (i == aspects.lastIndex) width - x else (width * a / total).toInt()
            Tile(x, 0, w, height).also { x += w }
        }
    }

    private fun visible(t: Tile, aspect: Float): Double {
        val w = min(t.width.toDouble(), t.height * aspect.toDouble())
        return w * w / aspect
    }
}

/** Now-playing details that AirPlay sends as a DMAP blob. */
data class TrackInfo(val title: String = "", val artist: String = "", val album: String = "") {
    companion object {
        fun parse(d: ByteArray): TrackInfo {
            val found = HashMap<String, String>()
            fun walk(from: Int, to: Int, depth: Int) {
                var at = from
                while (at + 8 <= to) {
                    val tag = String(d, at, 4, Charsets.ISO_8859_1)
                    val n = (0 until 4).fold(0) { a, i -> (a shl 8) or (d[at + 4 + i].toInt() and 0xFF) }
                    if (n < 0 || n > to - at - 8) return
                    if (tag == "mlit" && depth < 4) walk(at + 8, at + 8 + n, depth + 1)
                    else if (tag in WANTED) found[tag] = String(d, at + 8, n, Charsets.UTF_8)
                    at += 8 + n
                }
            }
            walk(0, d.size, 0)
            return TrackInfo(found["minm"].orEmpty(), found["asar"].orEmpty(), found["asal"].orEmpty())
        }

        private val WANTED = setOf("minm", "asar", "asal")
    }
}

/** Splits H.264/HEVC Annex B data and picks out what decoders and file writers need up front. */
object NalUnits {
    /** Start and end (without start codes) of every NAL unit. */
    fun ranges(d: ByteArray): List<IntRange> {
        val starts = ArrayList<Int>()
        var i = 0
        while (i + 2 < d.size) {
            if (d[i + 2] > 1) i += 3
            else if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 1) { starts += i + 3; i += 3 }
            else i++
        }
        return starts.mapIndexed { n, s ->
            var end = if (n + 1 < starts.size) starts[n + 1] - 3 else d.size
            while (end > s && d[end - 1].toInt() == 0) end--
            s until end
        }
    }

    private fun type(d: ByteArray, at: Int, h265: Boolean) =
        if (h265) (d[at].toInt() shr 1) and 0x3F else d[at].toInt() and 0x1F

    /** Looks only as far as the first picture data, which follows a few small headers. */
    fun isKeyFrame(d: ByteArray, h265: Boolean): Boolean {
        var i = 0
        while (i + 3 < d.size) {
            if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 1) {
                val t = type(d, i + 3, h265)
                if (h265 && t < 32) return t in 16..21
                if (!h265 && t in 1..5) return t == 5
                i += 3
            } else i++
        }
        return false
    }

    /** Parameter sets with start codes: SPS and PPS for H.264, VPS+SPS+PPS joined for HEVC. Null if absent. */
    fun parameterSets(d: ByteArray, h265: Boolean): List<ByteArray>? {
        val wanted = if (h265) listOf(32, 33, 34) else listOf(7, 8)
        val units = ranges(d).filter { !it.isEmpty() }
        val found = wanted.map { w -> units.firstOrNull { type(d, it.first, h265) == w } ?: return null }
            .map { byteArrayOf(0, 0, 0, 1) + d.copyOfRange(it.first, it.last + 1) }
        return if (h265) listOf(found.reduce { a, b -> a + b }) else found
    }
}
