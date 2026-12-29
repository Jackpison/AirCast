package com.aircast.app.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import com.aircast.app.R

/** A picture in the middle of fading rings. When [alive], the rings travel outwards, as while searching. */
@SuppressLint("ViewConstructor")
class Emblem(private val ui: Ui, icon: Int, alive: Boolean = false) : View(ui.c) {
    private val picture = context.getDrawable(icon)!!.mutate().apply { setTint(ui.accent) }
    private val gold = context.getColor(R.color.gold)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ui.dp(1.5f).toFloat() }
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ui.chosen }
    private val moving = alive && animates(ui.c)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        val x = width / 2f; val y = height / 2f
        val edge = minOf(x, y) - ring.strokeWidth
        val core = edge * CORE
        val shift = if (moving) SystemClock.uptimeMillis() % PERIOD / PERIOD.toFloat() else .5f
        for (i in 0 until RINGS) {
            val out = (i + shift) / RINGS // 0 at the disc, 1 at the edge
            ring.color = gold
            ring.alpha = (110 * (1 - out) * minOf(1f, out * 6)).toInt()
            canvas.drawCircle(x, y, core + (edge - core) * out, ring)
        }
        canvas.drawCircle(x, y, core, disc)
        val half = (core * .52f).toInt()
        picture.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
        picture.draw(canvas)
        if (moving) postInvalidateOnAnimation()
    }

    private companion object { const val RINGS = 3; const val CORE = .44f; const val PERIOD = 2400L }
}
