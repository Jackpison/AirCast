package com.aircast.core

/**
 * Apple Lossless decoder for AirPlay audio: 352 frames per packet, 16-bit stereo.
 *
 * Packets come from the network, so every read and write is bounds checked. A malformed packet
 * makes [decode] return null and can do no other harm.
 */
class AlacDecoder(private val frameLength: Int = 352) {
    private val residual = IntArray(frameLength)
    private val left = IntArray(frameLength)
    private val right = IntArray(frameLength)

    /** Returns interleaved s16le PCM, or null when the packet is damaged. */
    fun decode(packet: ByteArray): ByteArray? = try {
        decode(Bits(packet))
    } catch (e: IndexOutOfBoundsException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun decode(bits: Bits): ByteArray {
        val tag = bits.read(3)
        require(tag == TAG_MONO || tag == TAG_STEREO)
        val stereo = tag == TAG_STEREO
        bits.read(4) // element instance
        require(bits.read(12) == 0)
        val partial = bits.read(1) == 1
        val shifted = bits.read(2)
        val verbatim = bits.read(1) == 1
        require(shifted == 0) // only used above 16 bits
        val depth = if (stereo) 17 else 16
        val frames = if (partial) bits.read(32) else frameLength
        require(frames in 1..frameLength)

        var mixBits = 0
        var mixRes = 0
        if (verbatim) {
            val sampleBits = 16
            for (i in 0 until frames) {
                left[i] = signExtend(bits.read(if (stereo) depth else sampleBits), if (stereo) depth else sampleBits)
                if (stereo) right[i] = signExtend(bits.read(depth), depth)
            }
        } else {
            mixBits = bits.read(8)
            mixRes = bits.read(8).toByte().toInt()
            val a = readPredictor(bits)
            val b = if (stereo) readPredictor(bits) else null
            readChannel(bits, a, left, frames, depth)
            if (b != null) readChannel(bits, b, right, frames, depth)
        }

        val pcm = ByteArray(frames * 4)
        var o = 0
        for (i in 0 until frames) {
            val l: Int
            val r: Int
            if (!stereo) {
                l = left[i]; r = l
            } else if (mixRes != 0) {
                l = left[i] + right[i] - ((mixRes * right[i]) shr mixBits)
                r = l - right[i]
            } else {
                l = left[i]; r = right[i]
            }
            pcm[o++] = l.toByte(); pcm[o++] = (l shr 8).toByte()
            pcm[o++] = r.toByte(); pcm[o++] = (r shr 8).toByte()
        }
        return pcm
    }

    private class Predictor(val mode: Int, val shift: Int, val riceFactor: Int, val coefs: IntArray)

    private fun readPredictor(bits: Bits): Predictor {
        val mode = bits.read(4)
        val shift = bits.read(4)
        val rice = bits.read(3)
        return Predictor(mode, shift, rice, IntArray(bits.read(5)) { bits.read(16).toShort().toInt() })
    }

    private fun readChannel(bits: Bits, p: Predictor, out: IntArray, frames: Int, depth: Int) {
        readResidual(bits, p.riceFactor * RICE_HISTORY_MULT / 4, frames, depth)
        if (p.mode != 0) for (i in 1 until frames) residual[i] = signExtend(residual[i] + residual[i - 1], depth)
        predict(p, out, frames, depth)
    }

    /** Adaptive Golomb-Rice decoding with run-length coded zero blocks. */
    private fun readResidual(bits: Bits, historyMult: Int, frames: Int, depth: Int) {
        var history = RICE_INITIAL_HISTORY
        var signModifier = 0
        var i = 0
        while (i < frames) {
            val k = minOf(31 - Integer.numberOfLeadingZeros((history ushr 9) + 3), RICE_LIMIT)
            val value = readRice(bits, k, (1 shl k) - 1, depth)
            val folded = value + signModifier
            residual[i++] = if (folded and 1 == 0) folded ushr 1 else -((folded + 1) ushr 1)
            history = if (value > 0xFFFF) 0xFFFF else historyMult * folded + history - ((historyMult * history) ushr 9)
            signModifier = 0
            if (history < 128 && i < frames) {
                val zk = Integer.numberOfLeadingZeros(history) - 24 + ((history + 16) shr 6)
                val zeros = readZeroRun(bits, zk, ((1 shl zk) - 1) and ((1 shl RICE_LIMIT) - 1))
                require(zeros <= frames - i)
                residual.fill(0, i, i + zeros)
                i += zeros
                if (zeros < 65535) signModifier = 1
                history = 0
            }
        }
    }

    private fun readRice(bits: Bits, k: Int, m: Int, depth: Int): Int {
        val prefix = bits.unary(9)
        if (prefix == 9) return bits.read(depth)
        if (k == 1) return prefix
        val v = bits.peek(k)
        bits.skip(if (v >= 2) k else k - 1)
        return prefix * m + if (v >= 2) v - 1 else 0
    }

    private fun readZeroRun(bits: Bits, k: Int, m: Int): Int {
        val prefix = bits.unary(9)
        if (prefix == 9) return bits.read(16)
        val v = bits.peek(k)
        bits.skip(if (v >= 2) k else k - 1)
        return prefix * m + if (v >= 2) v - 1 else 0
    }

    /** Sign-LMS adaptive FIR prediction. */
    private fun predict(p: Predictor, out: IntArray, frames: Int, depth: Int) {
        val coefs = p.coefs
        val order = coefs.size
        out[0] = residual[0]
        if (order == 0) {
            residual.copyInto(out, 1, 1, frames)
            return
        }
        if (order == 31) {
            for (i in 1 until frames) out[i] = signExtend(residual[i] + out[i - 1], depth)
            return
        }
        for (i in 1..minOf(order, frames - 1)) out[i] = signExtend(residual[i] + out[i - 1], depth)
        val round = if (p.shift > 0) 1 shl (p.shift - 1) else 0
        for (i in order + 1 until frames) {
            val base = out[i - order - 1]
            var sum = 0
            for (k in 0 until order) sum += coefs[k] * (out[i - 1 - k] - base)
            var error = residual[i]
            out[i] = signExtend(error + base + ((sum + round) shr p.shift), depth)
            if (error == 0) continue
            val direction = if (error > 0) 1 else -1
            for (k in order - 1 downTo 0) {
                val diff = base - out[i - 1 - k]
                val sign = Integer.signum(diff) * direction
                coefs[k] = (coefs[k] - sign).toShort().toInt()
                error -= (order - k) * ((sign * diff) shr p.shift)
                if (error * direction <= 0) break
            }
        }
    }

    private fun signExtend(v: Int, bits: Int) = (v shl (32 - bits)) shr (32 - bits)

    /** Big-endian bit reader. Peeking may look past the end (as zeros); consuming may not. */
    private class Bits(private val data: ByteArray) {
        private var pos = 0
        private val size = data.size * 8

        fun peek(n: Int): Int {
            if (n == 0) return 0
            var acc = 0L
            val first = pos ushr 3
            for (i in 0 until 5) acc = (acc shl 8) or (if (first + i < data.size) data[first + i].toLong() and 0xFF else 0L)
            return ((acc shl (24 + (pos and 7))) ushr (64 - n)).toInt()
        }

        fun skip(n: Int) {
            pos += n
            if (pos > size) throw IndexOutOfBoundsException()
        }

        fun read(n: Int): Int = peek(n).also { skip(n) }

        /** Counts leading ones up to [max], consuming the closing zero when there is one. */
        fun unary(max: Int): Int {
            val ones = Integer.numberOfLeadingZeros(peek(max).inv() shl (32 - max)).coerceAtMost(max)
            skip(if (ones < max) ones + 1 else max)
            return ones
        }
    }

    private companion object {
        const val TAG_MONO = 0
        const val TAG_STEREO = 1
        const val RICE_HISTORY_MULT = 40
        const val RICE_INITIAL_HISTORY = 10
        const val RICE_LIMIT = 14
    }
}
