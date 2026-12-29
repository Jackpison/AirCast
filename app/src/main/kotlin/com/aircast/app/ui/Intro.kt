package com.aircast.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.aircast.app.R

/** The opening: the white side of the A rises, the gold side unfolds from behind it, the name slides out beside them, and the home page appears. */
@SuppressLint("ViewConstructor")
class Intro(ui: Ui, private val onDone: () -> Unit) : FrameLayout(ui.c) {
    private val size = ui.dp(if (ui.compact) 72 else 104)
    private val white = part(R.drawable.ic_mark_left)
    private val gold = part(R.drawable.ic_mark_right).apply { pivotX = size * .58f; pivotY = size * .12f } // the top of the A
    private val name = ui.wordmark(if (ui.compact) 46f else 68f).apply { setPadding(ui.dp(18), 0, 0, 0) }
    private val logo = ui.row(FrameLayout(context).apply { clipChildren = false; addView(gold, size, size); addView(white, size, size) }, name).apply { clipChildren = false }
    private val glide = DecelerateInterpolator(2f)
    private val player = ValueAnimator.ofFloat(0f, LENGTH).setDuration(LENGTH.toLong())

    init {
        setBackgroundColor(ui.ground)
        isClickable = true // nothing behind it can be tapped by mistake
        setOnClickListener { skip() }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        clipChildren = false
        addView(logo, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        at(0f)
        player.interpolator = LinearInterpolator()
        player.addUpdateListener { at(it.animatedValue as Float) }
        player.addListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) = onDone() })
    }

    private fun part(id: Int) = ImageView(context).apply { setImageResource(id) }

    /** Starts once the first picture is on the display, so that a slow device does not skip the beginning. */
    fun play() { post { postOnAnimation { player.start() } } }
    fun skip() = player.cancel()

    /** Shows the moment [ms] after the start. */
    fun at(ms: Float) {
        fun part(from: Int, to: Int) = glide.getInterpolation(((ms - from) / (to - from)).coerceIn(0f, 1f))
        val a = part(0, 360); val s = part(200, 620); val n = part(360, 720); val out = part(980, LENGTH.toInt())
        white.alpha = a; white.translationY = size * .3f * (1 - a)
        gold.alpha = (s * 5).coerceAtMost(1f); gold.rotation = FOLDED * (1 - s)
        name.alpha = n; name.translationX = -size * .35f * (1 - n)
        logo.translationX = name.width / 2f * (1 - n) // the mark stands in the middle until its name appears
        alpha = 1 - out
    }

    private companion object { const val LENGTH = 1200f; const val FOLDED = 44f }
}
