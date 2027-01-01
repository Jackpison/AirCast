package com.aircast.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallWatchTest {
    private val watch = StallWatch()

    @Test fun `a decoder that keeps up is left alone`() {
        for (t in 0L..20_000L step 16) { watch.fed(t); watch.gave(); assertFalse(watch.isStuck(t)) }
        assertFalse("nor when the screen stands still", watch.isStuck(1_000_000))
    }

    @Test fun `a few pictures may stay inside while the screen stands still`() {
        watch.fed(0); watch.gave()
        repeat(3) { watch.fed(10) }
        assertFalse(watch.isStuck(60_000))
    }

    @Test fun `a decoder that gives nothing back is stuck, and a fresh one gets more time`() {
        repeat(10) { watch.fed(it * 200L) }
        assertFalse(watch.isStuck(4_900))
        assertTrue(watch.isStuck(5_000))
        watch.reset()
        watch.fed(6_000); watch.gave()
        repeat(10) { watch.fed(7_000 + it * 200L) }
        assertFalse(watch.isStuck(8_900))
        assertTrue(watch.isStuck(9_000))
        watch.reset()
        assertFalse(watch.isStuck(20_000))
    }
}
