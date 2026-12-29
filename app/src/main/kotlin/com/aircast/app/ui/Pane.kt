package com.aircast.app.ui

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView

/** A scrolling area whose content can be replaced without the remote or the scroll position losing its place. */
class Pane(c: Context) : ScrollView(c) {
    private val holder = FrameLayout(c).apply { clipChildren = false; clipToPadding = false }

    val body get() = holder.getChildAt(0) as? android.view.ViewGroup

    init {
        isFillViewport = true; isVerticalScrollBarEnabled = false; isFocusable = false
        clipToPadding = false
        addView(holder, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    /** With [fresh], starts at the top, as for a new page. */
    fun show(body: View, fresh: Boolean = false) {
        val old = holder.getChildAt(0)
        val place = old?.focusables()?.indexOf(old.findFocus()) ?: -1
        val y = if (fresh) 0 else scrollY
        holder.addView(body, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (place >= 0 && width > 0) {
            // A view without a size cannot take focus. Move it over before the old view goes, or it would jump elsewhere.
            measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            layout(left, top, right, bottom)
            val spots = body.focusables()
            spots.getOrNull(if (fresh) 0 else place.coerceAtMost(spots.size - 1))?.requestFocus()
        }
        if (old != null) holder.removeView(old)
        scrollTo(0, y)
        post { scrollTo(0, y); findFocus()?.let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height), true) } }
    }
}
