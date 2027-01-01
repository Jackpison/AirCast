package com.aircast.core

/**
 * Notices a video decoder that takes pictures and gives none back, as some do when a phone turns.
 * A few may stay inside for good when the screen stands still, so fewer than [few] are no reason to worry.
 */
class StallWatch(private val limitMs: Long = 2_000, private val startMs: Long = 5_000, private val few: Int = 4) {
    private var inside = 0
    private var since = 0L
    private var works = false

    fun fed(nowMs: Long) { if (inside++ == 0) since = nowMs }
    fun gave() { inside = 0; works = true }
    fun reset() { inside = 0; works = false }

    /** A decoder that has just started may take longer for its first picture. */
    fun isStuck(nowMs: Long) = inside >= few && nowMs - since >= if (works) limitMs else startMs
}
