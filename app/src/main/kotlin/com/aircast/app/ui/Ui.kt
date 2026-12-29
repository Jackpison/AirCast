package com.aircast.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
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

    /** What the remote points at turns to gold with dark text. */
    private val focusFill = c.getColor(R.color.accent)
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

    private val ease = android.view.animation.DecelerateInterpolator(1.8f)

    /** The main choice: outlined in gold, so that it differs from what has the focus. */
    private fun chosen(radius: Number) = GradientDrawable().apply { setColor(0x33E2B64C); setStroke(dp(1.5f), accent); cornerRadius = dp(radius).toFloat() }

    /** Lets the parts of a page rise into place one after the other. */
    fun arrive(page: ViewGroup) {
        for (i in 0 until minOf(page.childCount, 7)) page.getChildAt(i).apply {
            alpha = 0f; translationY = dp(14).toFloat()
            animate().alpha(1f).translationY(0f).setStartDelay(i * 35L).setDuration(260).setInterpolator(ease).start()
        }
    }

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
        setTextColor(swap(if (primary) accent else cream, focusText))
        background = states(if (primary) chosen(24) else box(raisedHigh, 24), lit(24))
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
            // Lifts towards the viewer. Wide lines grow less, or they would touch their neighbours.
            val to = if (!has) 1f else if (view.width > dp(320)) 1.015f else 1.04f
            view.animate().scaleX(to).scaleY(to).translationZ(if (has) dp(10).toFloat() else 0f).setDuration(160).setInterpolator(ease).start()
        }
    }

    /** A selectable line: icon, title, second line, and a value or a switch on the right. */
    fun item(icon: Int?, title: String, detail: String? = null, value: String? = null, on: Boolean? = null, quiet: Boolean = false,
        onFocus: () -> Unit = {}, onClick: () -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = states(if (quiet) box(Color.TRANSPARENT) else surface(14), lit())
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
            paint.color = when { on -> if (lit) focusText else accent; lit -> 0x40171208; else -> raisedHigh }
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
            paint.color = 0x33F7F2E6
            canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
            paint.color = accent
            if (value > 0) canvas.drawRoundRect(0f, 0f, maxOf(h, width * value), h, h / 2, h / 2, paint)
        }
    }

    /** A raised surface: light falls on it from the top left, and a hairline catches the edge. */
    fun surface(radius: Number = 18): Drawable = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF272727.toInt(), 0xFF1D1D1D.toInt())).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(maxOf(1, dp(0.75f)), 0x29E9C872)
    }

    /** What the remote points at: polished gold. */
    fun lit(radius: Number = 14): Drawable = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFFFF1C9.toInt(), 0xFFE0B248.toInt()))
        .apply { cornerRadius = dp(radius).toFloat() }

    /** The dark room behind everything, lit by a lamp in the corner. */
    fun room(): Drawable = object : Drawable() {
        private val lamp = Paint()
        private val dusk = Paint()
        override fun onBoundsChange(b: Rect) {
            val w = b.width().toFloat(); val h = b.height().toFloat(); val r = maxOf(w, h)
            lamp.shader = RadialGradient(w, 0f, r * 0.75f, intArrayOf(0x2ED9A93A, 0x0FB8862B, 0), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            dusk.shader = RadialGradient(0f, h, r * 0.7f, 0x59000000, 0, Shader.TileMode.CLAMP)
        }
        override fun draw(canvas: Canvas) { canvas.drawColor(0xFF171717.toInt()); canvas.drawRect(bounds, dusk); canvas.drawRect(bounds, lamp) }
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(filter: android.graphics.ColorFilter?) = Unit
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
    }

    /** The banner on the home screen: words over threads of light that flow by. */
    fun banner(words: LinearLayout): FrameLayout = FrameLayout(c).apply {
        background = box(ground, 26)
        clipToOutline = true
        // The still picture shows at once, and stays on devices that have no decoder to spare.
        addView(ImageView(c).apply { setImageResource(R.drawable.threads); scaleType = ImageView.ScaleType.CENTER_CROP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, cover())
        addView(LoopView(c, R.raw.threads, 1344, 448), cover())
        addView(View(c).apply {
            background = GradientDrawable(if (compact) GradientDrawable.Orientation.BOTTOM_TOP else GradientDrawable.Orientation.LEFT_RIGHT,
                if (compact) intArrayOf(0xE6171717.toInt(), 0x99171717.toInt(), 0x33171717) else intArrayOf(0xF2171717.toInt(), 0xB8171717.toInt(), 0x00171717)).apply {
                cornerRadius = dp(26).toFloat(); setStroke(maxOf(1, dp(0.75f)), 0x47E9C872)
            }
        }, cover())
        addView(words, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, if (compact) Gravity.BOTTOM else Gravity.CENTER_VERTICAL))
        minimumHeight = dp(if (compact) 260 else 208)
    }

    /** As large as the frame turns out, without making it any larger. */
    private fun cover() = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)

    /** A small rounded label, such as a status. */
    fun chip(s: String, dot: Int) = row(View(c).apply { background = box(dot, 5); layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)) }, text(s, 14f, weight = 500), gap = 9).apply {
        background = box(0x1FFFFFFF, 16)
        setPadding(dp(12), dp(6), dp(14), dp(6))
        layoutParams = hug()
    }

    /** A tile about one kind of device. */
    fun device(icon: Int, name: String, detail: String, onClick: () -> Unit) = FrameLayout(c).apply {
        background = states(surface(), lit(18))
        addView(ImageView(c).apply {
            setImageResource(icon); imageTintList = swap(accent, focusText); isDuplicateParentStateEnabled = true
            background = states(ring(0x14E2B64C, 0x4DE2B64C), ring(0x14171208, 0x66171208)); setPadding(dp(11), dp(11), dp(11), dp(11))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.START or Gravity.TOP).apply { setMargins(dp(16), dp(16), 0, 0) })
        addView(column().apply {
            isDuplicateParentStateEnabled = true
            addView(text(name, 18f, weight = 500, lines = 1).child(cream), wide())
            addView(text(detail, 13f, lines = 4).child(muted).apply { setPadding(0, dp(3), 0, 0) }, wide())
        }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(74), dp(15), dp(12), dp(15)) })
        minimumHeight = dp(78)
        contentDescription = "$name. $detail"
        clickable(this, onClick = onClick)
    }

    private fun ring(fill: Int, line: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill); setStroke(maxOf(1, dp(1f)), line) }

    /** A card with an icon, a name, a line about it, and its value or a switch in the corner. */
    fun tile(icon: Int, name: String, detail: String? = null, value: String? = null, on: Boolean? = null, onClick: () -> Unit) = column().apply {
        background = states(surface(), lit(18))
        setPadding(dp(16), dp(14), dp(16), dp(14))
        val top = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; isDuplicateParentStateEnabled = true }
        top.addView(ImageView(c).apply {
            setImageResource(icon)
            imageTintList = swap(if (on == false) muted else accent, focusText)
            background = states(box(if (on == false) raisedHigh else 0x24E2B64C, 11), box(0x1F171208, 11))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isDuplicateParentStateEnabled = true
        }, LinearLayout.LayoutParams(dp(38), dp(38)))
        top.addView(text(value.orEmpty(), 15f, weight = 500, lines = 1).child(accent).apply { gravity = Gravity.END; setPadding(dp(8), 0, 0, 0) }, share())
        if (on != null) top.addView(Switch(on), LinearLayout.LayoutParams(dp(40), dp(24)))
        addView(top, wide())
        addView(text(name, 17f, weight = 500, lines = 1).child(cream).apply { setPadding(0, dp(10), 0, 0) }, wide())
        if (!detail.isNullOrEmpty()) addView(text(detail, 13f, lines = 2).child(muted).apply { setPadding(0, dp(1), 0, 0) }, wide())
        contentDescription = listOfNotNull(name, value, detail, on?.let { if (it) "On" else "Off" }).joinToString(". ")
        clickable(this, onClick = onClick)
    }

    /** Tiles of equal size in rows, two across on phones. */
    fun grid(tiles: List<View>, across: Int): LinearLayout {
        val columns = if (compact) 2 else across
        return column(gap = 12).apply {
            tiles.chunked(columns).forEach { line ->
                addView(row(gap = 12).apply {
                    line.forEach { addView(it, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
                    repeat(columns - line.size) { addView(View(c), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
                }, wide())
            }
        }
    }

    fun features(list: List<Feature>, across: Int) = grid(list.map { f -> tile(f.icon, f.name, f.detail, f.value, f.on, f.act) }, across)

    fun card(vararg children: View, gap: Number = 6) = column(*children, gap = gap).apply {
        background = surface()
        setPadding(dp(20), dp(18), dp(20), dp(18))
    }

    fun qr(content: String, size: Number): ImageView {
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0)
        val pixels = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) 0xFF171717.toInt() else 0xFFF7F2E6.toInt() }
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
