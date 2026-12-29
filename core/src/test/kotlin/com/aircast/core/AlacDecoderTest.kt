package com.aircast.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random

class AlacDecoderTest {
    private fun resource(name: String) = javaClass.getResourceAsStream("/$name")!!.readBytes()
    private val packets = ByteBuffer.wrap(resource("alac-packets.bin")).let { b ->
        generateSequence { if (b.hasRemaining()) ByteArray(b.getShort().toInt() and 0xFFFF).also { b.get(it) } else null }.toList()
    }

    @Test fun `matches ffmpeg bit for bit, including silence, noise and a short frame`() {
        val decoder = AlacDecoder(4096) // the packet size ffmpeg writes
        val out = packets.map { decoder.decode(it)!! }.reduce { a, b -> a + b }
        assertArrayEquals(resource("alac-expected.pcm"), out)
    }

    @Test fun `damaged packets are rejected, never fatal`() {
        val random = Random(42)
        val decoder = AlacDecoder()
        repeat(40_000) {
            val p = packets[random.nextInt(packets.size)].copyOf(1 + random.nextInt(9000))
            repeat(random.nextInt(8)) { p[random.nextInt(p.size)] = random.nextInt().toByte() }
            decoder.decode(p)?.let { out -> assertTrue(out.size <= 1408) }
        }
        assertNull(decoder.decode(ByteArray(0)))
    }
}
