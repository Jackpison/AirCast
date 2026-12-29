package com.aircast.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aircast.app.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/** The handful of building blocks that every screen shares. */
class Ui(val c: Context) {
    val ground = c.getColor(R.color.ground)
    val raised = c.getColor(R.color.raised)
    val raisedHigh = c.getColor(R.color.raised_high)
    val cream = c.getColor(R.color.cream)
    val muted = c.getColor(R.color.muted)
    val accent = c.getColor(R.color.accent)
    val onAccent = c.getColor(R.color.on_accent)
    val danger = c.getColor(R.color.danger)
    val good = c.getColor(R.color.good)

    fun dp(v: Number) = (v.toFloat() * c.resources.displayMetrics.density + 0.5f).toInt()

    /** Phones and narrow windows get a single column. */
    val compact get() = c.resources.configuration.screenWidthDp < 720

    fun text(s: CharSequence, size: Float, color: Int = cream, weight: Int = 400, lines: Int = 0) = TextView(c).apply {
        text = s
        textSize = size
        setTextColor(color)
        typeface = when {
            weight >= 700 -> Typeface.create("sans-serif", Typeface.BOLD)
            weight >= 500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
        if (lines > 0) { maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END }
    }

    fun box(color: Int, radius: Number = 14) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    fun states(normal: Drawable, focused: Drawable) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), focused)
        addState(intArrayOf(android.R.attr.state_pressed), focused)
        addState(intArrayOf(), normal)
    }

    fun column(vararg children: View, gap: Number = 0) = stack(LinearLayout.VERTICAL, gap, children)
    fun row(vararg children: View, gap: Number = 0) = stack(LinearLayout.HORIZONTAL, gap, children).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun stack(direction: Int, gap: Number, children: Array<out View>) = LinearLayout(c).apply {
        orientation = direction
        clipChildren = false // focused items grow a little
        clipToPadding = false
        if (gap.toFloat() > 0) {
            dividerDrawable = GradientDrawable().apply { setColor(Color.TRANSPARENT); setSize(dp(gap), dp(gap)) }
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        }
        children.forEach { addView(it) }
    }

    fun icon(id: Int, size: Number, color: Int = cream) = ImageView(c).apply {
        setImageResource(id)
        imageTintList = ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** Colours that swap when the view, or the card around it, has focus. */
    fun swap(normal: Int, focused: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused),
        intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(focused, focused, normal))

    fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = text(label, 17f, weight = 500).apply {
        setTextColor(swap(if (primary) onAccent else cream, onAccent))
        background = states(box(if (primary) accent else raisedHigh), box(if (primary) cream else accent))
        setPadding(dp(22), dp(13), dp(22), dp(13))
        gravity = Gravity.CENTER
        clickable(this, onClick)
    }

    fun clickable(v: View, onClick: () -> Unit) {
        v.isFocusable = true
        v.isClickable = true
        v.setOnClickListener { onClick() }
        v.setOnFocusChangeListener { view, has ->
            val to = if (has) 1.03f else 1f
            view.animate().scaleX(to).scaleY(to).setDuration(110).start()
        }
    }

    /** A selectable line: icon, title, second line, and a value on the right. */
    fun item(icon: Int?, title: String, detail: String? = null, value: String? = null, onClick: () -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = states(box(raised), box(accent))
        setPadding(dp(18), dp(14), dp(18), dp(14))
        if (icon != null) addView(ImageView(c).apply {
            setImageResource(icon)
            imageTintList = swap(accent, onAccent)
            isDuplicateParentStateEnabled = true
        }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(16) })
        addView(column().apply {
            isDuplicateParentStateEnabled = true
            addView(text(title, 18f, weight = 500, lines = 2).child(cream))
            if (!detail.isNullOrEmpty()) addView(text(detail, 14f, lines = 3).child(muted))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (value != null) addView(text(value, 16f, weight = 500, lines = 1).child(accent).apply {
            setPadding(dp(16), 0, 0, 0)
            maxWidth = dp(260)
        })
        clickable(this, onClick)
    }

    private fun TextView.child(color: Int) = apply { setTextColor(swap(color, onAccent)); isDuplicateParentStateEnabled = true }

    fun card(vararg children: View, gap: Number = 6) = column(*children, gap = gap).apply {
        background = box(raised, 18)
        setPadding(dp(20), dp(18), dp(20), dp(18))
    }

    fun qr(content: String, size: Number): ImageView {
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0)
        val pixels = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) 0xFF111315.toInt() else 0xFFF6F0E4.toInt() }
        val b = Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888)
        return ImageView(c).apply {
            // Nearest-neighbour scaling keeps the squares sharp.
            setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, b).apply { isFilterBitmap = false; setAntiAlias(false) })
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = box(cream, 14)
            clipToOutline = true
            contentDescription = "QR code for $content"
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        }
    }

    companion object {
        fun fill() = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        fun wide(weight: Float = 0f) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, weight)
        fun share(weight: Float = 1f) = LinearLayout.LayoutParams(0, WRAP_CONTENT, weight)
    }
}

fun ViewGroup.keepFocusWhile(block: () -> Unit) {
    val index = focusedChild?.let { indexOfChild(it) } ?: -1
    block()
    if (index >= 0) getChildAt(index.coerceAtMost(childCount - 1))?.requestFocus()
}
