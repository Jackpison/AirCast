package com.aircast.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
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

    /** What the remote points at turns cream with dark text, so it stands out from everything orange. */
    private val focusFill = cream
    private val focusText = onAccent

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

    /** Headings, in AirCast's own typeface. */
    fun display(s: CharSequence, size: Float, lines: Int = 0) = text(s, size, lines = lines).apply {
        typeface = heading(c)
        letterSpacing = -0.015f
        includeFontPadding = false
    }

    /** A heading on one line, as large as fits; very long ones get two lines. */
    fun headline(s: CharSequence, sizes: List<Float>, width: Number) = display(s, sizes.last(), lines = 2).apply {
        for (size in sizes) { textSize = size; if (paint.measureText(s.toString()) <= dp(width)) break }
    }

    /** A small label above a group of items. */
    fun label(s: String) = text(s, 14f, muted, 500).apply { setPadding(dp(4), dp(14), 0, dp(2)) }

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
        setTextColor(swap(if (primary) onAccent else cream, focusText))
        background = states(box(if (primary) accent else raisedHigh, 24), box(focusFill, 24))
        setPadding(dp(24), dp(12), dp(24), dp(12))
        gravity = Gravity.CENTER
        clickable(this, onClick = onClick)
    }

    fun clickable(v: View, onFocus: () -> Unit = {}, onClick: () -> Unit) {
        v.isFocusable = true
        v.isClickable = true
        v.setOnClickListener { onClick() }
        v.setOnFocusChangeListener { view, has ->
            if (has) onFocus()
            val to = if (has) 1.02f else 1f
            view.animate().scaleX(to).scaleY(to).setDuration(110).start()
        }
    }

    /** A selectable line: icon, title, second line, and a value or a switch on the right. */
    fun item(icon: Int?, title: String, detail: String? = null, value: String? = null, on: Boolean? = null, quiet: Boolean = false,
        onFocus: () -> Unit = {}, onClick: () -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = states(box(if (quiet) Color.TRANSPARENT else raised), box(focusFill))
        setPadding(dp(18), dp(14), dp(18), dp(14))
        if (icon != null) addView(ImageView(c).apply {
            setImageResource(icon)
            imageTintList = swap(accent, focusText)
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
        if (on != null) {
            addView(Switch(on), LinearLayout.LayoutParams(dp(44), dp(26)).apply { marginStart = dp(16) })
            contentDescription = listOfNotNull(title, detail, if (on) "On" else "Off").joinToString(". ")
        }
        clickable(this, onFocus, onClick)
    }

    private fun TextView.child(color: Int) = apply { setTextColor(swap(color, focusText)); isDuplicateParentStateEnabled = true }

    private inner class Switch(private val on: Boolean) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        init { isDuplicateParentStateEnabled = true; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }

        override fun onDraw(canvas: Canvas) {
            val lit = isPressed || drawableState.contains(android.R.attr.state_focused)
            val h = height.toFloat()
            paint.color = when { on -> if (lit) focusText else accent; lit -> 0x401B0E04; else -> raisedHigh }
            canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
            paint.color = when { on -> if (lit) focusFill else onAccent; lit -> focusText; else -> muted }
            canvas.drawCircle(if (on) width - h / 2 else h / 2, h / 2, h * 0.34f, paint)
        }
    }

    /** A thin line that fills up from the left. */
    inner class Progress : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var value = 0f
            set(v) { field = v.coerceIn(0f, 1f); invalidate() }

        override fun onDraw(canvas: Canvas) {
            val h = height.toFloat()
            paint.color = 0x33F6F0E4
            canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
            paint.color = accent
            if (value > 0) canvas.drawRoundRect(0f, 0f, maxOf(h, width * value), h, h / 2, h / 2, paint)
        }
    }

    /** The beam of light from AirCast's mark, large and faint, behind the home screen. */
    fun beam(): Drawable = object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()

        override fun onBoundsChange(b: Rect) {
            val w = b.width().toFloat(); val h = b.height().toFloat()
            path.reset()
            path.moveTo(w * 0.34f, h); path.lineTo(w * 0.93f, 0f); path.lineTo(w, 0f); path.lineTo(w, h * 0.12f); path.lineTo(w * 0.8f, h); path.close()
            paint.shader = LinearGradient(w * 0.95f, 0f, w * 0.55f, h, 0x2BFF8A3D, 0x00FF8A3D, Shader.TileMode.CLAMP)
        }

        override fun draw(canvas: Canvas) = canvas.drawPath(path, paint)
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(filter: android.graphics.ColorFilter?) = Unit
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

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
        private var headingFace: Typeface? = null
        private fun heading(c: Context) = headingFace ?: runCatching { Typeface.createFromAsset(c.assets, "fonts/bricolage-bold.ttf") }
            .getOrDefault(Typeface.DEFAULT_BOLD).also { headingFace = it }

        /** Minutes and seconds, as players show them. */
        fun clock(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

        fun fill() = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
        fun wide(weight: Float = 0f) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, weight)
        fun share(weight: Float = 1f) = LinearLayout.LayoutParams(0, WRAP_CONTENT, weight)
        fun hug() = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
    }
}

fun View.focusables(): List<View> = getFocusables(View.FOCUS_FORWARD)

fun ViewGroup.keepFocusWhile(block: () -> Unit) {
    val index = focusedChild?.let { indexOfChild(it) } ?: -1
    block()
    if (index >= 0) getChildAt(index.coerceAtMost(childCount - 1))?.requestFocus()
}
