package com.aircast.core

/**
 * Notices a screen capture that gives no more pictures. That is normal while the screen stands still, so the screen is
 * drawn once more first. Only when even that brings no picture is the encoder stuck.
 */
class SilenceWatch(private val stillMs: Long = 5_000, private val answerMs: Long = 2_000, private val tries: Int = 2) {
    enum class Act { NOTHING, DRAW_AGAIN, REPLACE }

    private var pictures = -1
    private var since = 0L
    private var asked = false
    private var replaced = 0

    /** To be told regularly how many [pictures] there were so far. */
    fun look(pictures: Int, nowMs: Long): Act {
        if (pictures != this.pictures) {
            reset(pictures, nowMs)
            return Act.NOTHING
        }
        // A new encoder that changes nothing was not the reason: an app that is shared alone may be out of sight.
        if (replaced >= tries || nowMs - since < if (asked) answerMs else stillMs) return Act.NOTHING
        since = nowMs
        asked = !asked
        if (asked) return Act.DRAW_AGAIN
        replaced++
        return Act.REPLACE
    }

    /** Starts over, for example while the screen is off. */
    fun reset(pictures: Int, nowMs: Long) { this.pictures = pictures; since = nowMs; asked = false; replaced = 0 }
}
