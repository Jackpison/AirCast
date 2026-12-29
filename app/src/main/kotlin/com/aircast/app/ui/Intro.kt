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

/** The opening: the arrow glides into the screen, the name slides out beside it, and the home page appears. */
@SuppressLint("ViewConstructor")
class Intro(ui: Ui, private val onDone: () -> Unit) : FrameLayout(ui.c) {
    private val size = ui.dp(if (ui.compact) 72 else 104)
    private val screen = part(R.drawable.ic_mark_screen)
    private val arrow = part(R.drawable.ic_mark_play)
    private val name = ui.display("AirCast", if (ui.compact) 46f else 68f).apply { setPadding(ui.dp(18), 0, 0, 0) }
    private val logo = ui.row(FrameLayout(context).apply { clipChildren = false; addView(screen, size, size); addView(arrow, size, size) }, name).apply { clipChildren = false }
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
        val a = part(0, 420); val s = part(120, 480); val n = part(360, 720); val out = part(980, LENGTH.toInt())
        arrow.alpha = a; arrow.translationX = -size * 1.1f * (1 - a)
        screen.alpha = s; screen.scaleX = .82f + .18f * s; screen.scaleY = screen.scaleX
        name.alpha = n; name.translationX = -size * .35f * (1 - n)
        logo.translationX = name.width / 2f * (1 - n) // the mark stands in the middle until its name appears
        alpha = 1 - out
    }

    private companion object { const val LENGTH = 1200f }
}
