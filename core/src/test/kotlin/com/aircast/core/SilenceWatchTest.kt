package com.aircast.core

import com.aircast.core.SilenceWatch.Act
import org.junit.Assert.assertEquals
import org.junit.Test

class SilenceWatchTest {
    private val watch = SilenceWatch()
    private val done = ArrayList<Pair<Long, Act>>()

    /** Looks twice a second, as the phone does. [pictures] says how many there were at a time. */
    private fun run(from: Long, to: Long, pictures: (Long) -> Int) {
        for (t in from..to step 500) watch.look(pictures(t), t).let { if (it != Act.NOTHING) done += t to it }
    }

    @Test fun `pictures that keep coming need nothing`() {
        run(0, 60_000) { (it / 16).toInt() }
        assertEquals(emptyList<Any>(), done)
    }

    @Test fun `a screen that stands still is drawn again, and its encoder stays`() {
        var n = 5
        for (t in 0L..30_000 step 500) if (watch.look(n, t).also { if (it != Act.NOTHING) done += t to it } == Act.DRAW_AGAIN) n++
        assertEquals(setOf(Act.DRAW_AGAIN), done.map { it.second }.toSet())
    }

    @Test fun `an encoder that stays silent is replaced within seconds`() {
        run(0, 7_000) { 7 }
        assertEquals(listOf(5_000L to Act.DRAW_AGAIN, 7_000L to Act.REPLACE), done)
    }

    @Test fun `it gives up when new encoders do not help, until there are pictures again`() {
        run(0, 120_000) { 7 }
        assertEquals(2, done.count { it.second == Act.REPLACE })
        done.clear()
        run(120_500, 121_000) { 8 }
        run(121_500, 128_000) { 8 }
        assertEquals(listOf(Act.DRAW_AGAIN, Act.REPLACE), done.map { it.second })
    }
}
