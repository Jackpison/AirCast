package com.aircast.core

import java.io.ByteArrayOutputStream

/**
 * Tells decoders that the pictures of a live H.264 stream come in the order they are shown.
 *
 * iPhones never send them out of order, but do not say so. A decoder then has to hold back several pictures in case an
 * earlier one follows. On a still screen, where few pictures come, that is a visible lag when something starts to move.
 */
object H264Order {
    /** [frame] with that promise in its header. The same array when there is no header, or nothing to add. */
    fun promise(frame: ByteArray): ByteArray {
        var i = 0
        while (i + 3 < frame.size) {
            if (frame[i].toInt() != 0 || frame[i + 1].toInt() != 0 || frame[i + 2].toInt() != 1) { i++; continue }
            val start = i + 3
            when (frame[start].toInt() and 0x1F) {
                in 1..5 -> return frame // the picture itself: no header came before it
                7 -> {
                    var end = start
                    while (end < frame.size && !(end + 2 < frame.size && frame[end].toInt() == 0 && frame[end + 1].toInt() == 0 && frame[end + 2] in 0..1)) end++
                    val header = runCatching { rewrite(frame.copyOfRange(start, end)) }.getOrNull() ?: return frame
                    return frame.copyOfRange(0, start) + header + frame.copyOfRange(end, frame.size)
                }
            }
            i = start
        }
        return frame
    }

    /** The sequence header with the promise, or null when it is there already. Throws on a broken header. */
    private fun rewrite(header: ByteArray): ByteArray? {
        val r = Bits(unescape(header))
        val out = BitWriter()
        r.skip(8)
        val profile = r.read(8)
        r.skip(16)
        r.ue()
        if (profile in HIGH) {
            val chroma = r.ue()
            if (chroma == 3) r.skip(1)
            r.ue(); r.ue(); r.skip(1)
            if (r.flag()) repeat(if (chroma == 3) 12 else 8) { list -> if (r.flag()) scalingList(r, if (list < 6) 16 else 64) }
        }
        r.ue()
        when (r.ue()) {
            0 -> r.ue()
            1 -> { r.skip(1); r.ue(); r.ue(); repeat(r.ue().also { require(it <= 255) }) { r.ue() } }
        }
        val references = r.ue()
        require(references <= 16)
        r.skip(1); r.ue(); r.ue()
        if (!r.flag()) r.skip(1)
        r.skip(1)
        if (r.flag()) repeat(4) { r.ue() }

        if (r.flag()) {
            if (r.flag() && r.read(8) == 255) r.skip(32)
            if (r.flag()) r.skip(1)
            if (r.flag()) { r.skip(4); if (r.flag()) r.skip(24) }
            if (r.flag()) { r.ue(); r.ue() }
            if (r.flag()) r.skip(65)
            val nal = r.flag(); if (nal) timing(r)
            val vcl = r.flag(); if (vcl) timing(r)
            if (nal || vcl) r.skip(1)
            r.skip(1)
            val before = r.at
            if (r.flag()) {
                r.skip(1); repeat(4) { r.ue() }
                if (r.ue() == 0) return null
            }
            out.copy(r, before)
        } else {
            out.copy(r, r.at - 1)
            out.bits(1, 1); out.bits(0, 8) // a description of the picture that says nothing else
        }
        out.bits(1, 1); out.bits(1, 1)
        out.ue(2); out.ue(1); out.ue(15); out.ue(15) // what the standard assumes when nothing is said
        out.ue(0) // pictures out of order
        out.ue(maxOf(1, references))
        out.bits(1, 1)
        return escape(out.finish())
    }

    private fun scalingList(r: Bits, size: Int) {
        var last = 8
        var next = 8
        repeat(size) {
            if (next != 0) { val v = r.ue(); next = (last + (if (v % 2 == 1) (v + 1) / 2 else -(v / 2)) + 256) and 0xFF }
            if (next != 0) last = next
        }
    }

    private fun timing(r: Bits) {
        val n = r.ue() + 1
        require(n <= 32)
        r.skip(8)
        repeat(n) { r.ue(); r.ue(); r.skip(1) }
        r.skip(20)
    }

    private fun unescape(d: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(d.size)
        var zeros = 0
        for (b in d) {
            if (zeros >= 2 && b.toInt() == 3) { zeros = 0; continue }
            zeros = if (b.toInt() == 0) zeros + 1 else 0
            out.write(b.toInt())
        }
        return out.toByteArray()
    }

    private fun escape(d: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(d.size + 4)
        var zeros = 0
        for (b in d) {
            if (zeros >= 2 && b in 0..3) { out.write(3); zeros = 0 }
            zeros = if (b.toInt() == 0) zeros + 1 else 0
            out.write(b.toInt())
        }
        return out.toByteArray()
    }

    private class Bits(val d: ByteArray) {
        var at = 0
        fun bit(): Int { require(at < d.size * 8); return (d[at shr 3].toInt() shr (7 - (at++ and 7))) and 1 }
        fun flag() = bit() == 1
        fun read(n: Int): Int { var v = 0; repeat(n) { v = (v shl 1) or bit() }; return v }
        fun skip(n: Int) { at += n; require(at <= d.size * 8) }
        fun ue(): Int {
            var zeros = 0
            while (bit() == 0) require(++zeros < 31)
            return (1 shl zeros) - 1 + read(zeros)
        }
    }

    private class BitWriter {
        private val out = ByteArrayOutputStream()
        private var byte = 0
        private var count = 0
        fun bits(v: Int, n: Int) { for (i in n - 1 downTo 0) { byte = (byte shl 1) or ((v shr i) and 1); if (++count == 8) { out.write(byte); byte = 0; count = 0 } } }
        fun ue(v: Int) { val n = 32 - Integer.numberOfLeadingZeros(v + 1); bits(0, n - 1); bits(v + 1, n) }
        fun copy(from: Bits, end: Int) { from.at = 0; while (from.at < end) bits(from.bit(), 1) }
        fun finish(): ByteArray { if (count > 0) bits(0, 8 - count); return out.toByteArray() }
    }

    private val HIGH = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)
}
