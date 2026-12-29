package com.aircast.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class TuningTest {
    @Test fun `clock ignores jitter and follows drift`() {
        val c = SyncClock(100_000)
        val jitter = longArrayOf(30_000, 0, 50_000, 10_000)
        var last = 0L
        for (i in 0 until 3000) {
            val pts = i * 16_667L
            val drift = pts / 10_000 // 100 ppm
            last = c.target(pts, 5_000_000 + pts + drift + jitter[i % 4]) - pts
        }
        val ideal = 5_000_000 + 100_000 + 3000 * 16_667L / 10_000
        assertTrue("off by ${last - ideal}", kotlin.math.abs(last - ideal) < 3_000)
        assertEquals(9_100_000L, c.target(0, 9_000_000)) // a restarted sender
    }

    @Test fun `audio stays close to the picture`() {
        val s = AudioSync()
        assertEquals(AudioSync.Play, s.decide(100_000, 90_000, 50_000))
        assertEquals(AudioSync.Pad(100_000), s.decide(0, 100_000, 0))
        assertEquals(AudioSync.Drop, s.decide(300_000, 100_000, 250_000))
        assertEquals("until it has caught up", AudioSync.Drop, s.decide(160_000, 100_000, 100_000))
        assertEquals(AudioSync.Play, s.decide(110_000, 100_000, 80_000))
    }

    @Test fun `a TV that is slow by itself still plays`() {
        val s = AudioSync()
        var queued = 0L
        var played = 0
        repeat(2000) { // 10 ms blocks on a TV that adds 400 ms
            if (s.decide(400_000 + queued, 100_000, queued) == AudioSync.Play) { played++; queued += 10_000 }
            queued = maxOf(0, queued - 10_000)
        }
        assertEquals(2000, played)
    }

    @Test fun `sound that is sent ahead stays with the picture`() {
        val c = SyncClock(100_000)
        assertNull(c.follow(0, 0))
        val picture = c.target(1_000_000, 5_030_000)
        assertEquals(picture, c.follow(1_000_000, 4_780_000)) // sent 0.25 s before the picture of the same moment
        assertEquals("the picture's timing is unchanged", picture + 16_667, c.target(1_016_667, 5_046_667))
        assertNull("an unrelated clock is not followed", c.follow(90_000_000, 5_000_000))
    }

    @Test fun `bitrate backs off fast and recovers slowly`() {
        val a = AdaptiveBitrate(1_000_000, 10_000_000, 8_000_000)
        assertEquals(5_600_000, a.update(1_000_000))
        repeat(5) { assertNull(a.update(0)) }
        assertEquals(6_440_000, a.update(0))
        repeat(30) { a.update(9_000_000) }
        assertEquals(1_000_000, a.bitrate)
    }

    @Test fun `layouts fill the screen without overlap`() {
        val phone = 9f / 19.5f
        val wide = 16f / 9
        assertEquals(listOf(Tile(0, 0, 1920, 1080)), ScreenLayout.arrange(1, listOf(phone), 1920, 1080))
        val mixed = ScreenLayout.arrange(2, listOf(wide, phone), 1920, 1080)
        assertTrue("the wide screen gets more room: $mixed", mixed[0].width > 2 * mixed[1].width)
        for (n in 1..4) for (aspects in listOf(List(n) { phone }, List(n) { wide }, List(n) { if (it % 2 == 0) wide else phone })) {
            val tiles = ScreenLayout.arrange(n, aspects, 1920, 1080)
            assertEquals(n, tiles.size)
            tiles.forEach { assertTrue("$it", it.x >= 0 && it.y >= 0 && it.width > 0 && it.x + it.width <= 1920 && it.y + it.height <= 1080) }
            for (i in tiles.indices) for (j in 0 until i) {
                val a = tiles[i]; val b = tiles[j]
                assertTrue(a.x >= b.x + b.width || b.x >= a.x + a.width || a.y >= b.y + b.height || b.y >= a.y + a.height)
            }
        }
    }

    @Test fun `track details`() {
        fun tag(name: String, body: ByteArray) = ByteArrayOutputStream().apply {
            write(name.toByteArray()); write(byteArrayOf(0, 0, (body.size shr 8).toByte(), body.size.toByte())); write(body)
        }.toByteArray()
        val blob = tag("mlit", tag("minm", "Señorita".toByteArray()) + tag("asar", "A".toByteArray()))
        assertEquals(TrackInfo("Señorita", "A", ""), TrackInfo.parse(blob))
        TrackInfo.parse(blob.copyOf(20)); TrackInfo.parse(byteArrayOf(109, 108, 105, 116, -1, -1, -1, -1))
    }

    @Test fun `H264 parameter sets`() {
        val sps = byteArrayOf(0, 0, 0, 1, 0x67, 1, 2); val pps = byteArrayOf(0, 0, 0, 1, 0x68, 3)
        val idr = byteArrayOf(0, 0, 1, 0x65, 9, 9)
        val frame = sps + pps + idr
        assertTrue(NalUnits.isKeyFrame(frame, false))
        assertFalse(NalUnits.isKeyFrame(byteArrayOf(0, 0, 0, 1, 0x41, 5), false))
        val sets = NalUnits.parameterSets(frame, false)!!
        assertArrayEquals(sps, sets[0]); assertArrayEquals(pps, sets[1])
        assertNull(NalUnits.parameterSets(idr, false))
    }
}
