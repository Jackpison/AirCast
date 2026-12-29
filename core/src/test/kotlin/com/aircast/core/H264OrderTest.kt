package com.aircast.core

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class H264OrderTest {
    private val start = byteArrayOf(0, 0, 0, 1)
    private val rest = start + byteArrayOf(0x68, 0x4E, 0x3C, 0x80.toByte()) + start + byteArrayOf(0x65, 1, 2, 3)
    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Made with x264 and checked with FFmpeg: the same header without and with the promise. */
    private val silent = bytes("6764001facb2009408bc45cd4040404080")
    private val promised = bytes("6764001facb2009408bc45cd40404041b4100849")

    @Test fun `adds the promise and leaves the rest alone`() =
        assertArrayEquals(start + promised + rest, H264Order.promise(start + silent + rest))

    @Test fun `says it only once`() {
        val done = start + promised + rest
        assertSame(done, H264Order.promise(done))
    }

    @Test fun `leaves pictures without a header alone`() {
        val picture = start + byteArrayOf(0x65, 1, 2, 3)
        assertSame(picture, H264Order.promise(picture))
    }

    @Test fun `survives broken headers`() {
        val random = Random(7)
        repeat(20_000) {
            val header = silent.copyOf(2 + random.nextInt(silent.size - 1))
            repeat(1 + random.nextInt(4)) { header[1 + random.nextInt(header.size - 1)] = random.nextInt(256).toByte() }
            H264Order.promise(start + header + rest)
            H264Order.promise(start + header)
        }
    }
}
