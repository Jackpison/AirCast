package com.aircast.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.CornerPathEffect
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.PathShape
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
import com.aircast.app.App
import com.aircast.app.R
import com.aircast.core.Qr

/** The handful of building blocks that every screen shares. */
class Ui(val c: Context) {
    val ground = c.getColor(R.color.ground)
    val raised = c.getColor(R.color.raised)
    val raisedHigh = c.getColor(R.color.raised_high)
    val cream = c.getColor(R.color.cream)
    val muted = c.getColor(R.color.muted)
    /** Between the two: values, icons at rest, and words on a banner. */
    val soft = c.getColor(R.color.soft)
    val accent = c.getColor(R.color.accent)
    val onAccent = c.getColor(R.color.on_accent)
    val danger = c.getColor(R.color.danger)
    val good = c.getColor(R.color.good)

    private val gold = c.getColor(R.color.gold)
    private val edge = c.getColor(R.color.edge)
    private val tint = c.getColor(R.color.tint)

    /** Behind what is open or picked. */
    val chosen = c.getColor(R.color.chosen)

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

    /** AirCast's name in its two colours. */
    fun wordmark(size: Float) = display(android.text.SpannableString("AirCast").apply { setSpan(android.text.style.ForegroundColorSpan(accent), 3, 7, 0) }, size)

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

    fun box(color: Int, radius: Number = 14) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private val ease = android.view.animation.DecelerateInterpolator(1.8f)

    private fun framed(fill: Int, line: Int, radius: Number, width: Number = 1) = box(fill, radius).apply { setStroke(maxOf(1, dp(width)), line) }

    /** Lets the parts of a page rise into place one after the other. */
    fun arrive(page: ViewGroup) {
        for (i in 0 until minOf(page.childCount, 7)) page.getChildAt(i).apply {
            alpha = 0f; translationY = dp(14).toFloat()
            animate().alpha(1f).translationY(0f).setStartDelay(i * 35L).setDuration(260).setInterpolator(ease).withLayer().start()
        }
    }

    /** Fades [v] in, or out and away. [from] is how far below its place it starts and ends. */
    fun fade(v: View, show: Boolean, from: Number = 0, done: () -> Unit = {}) {
        v.animate().cancel()
        val away = dp(from).toFloat()
        if (show) {
            if (v.visibility != View.VISIBLE) { v.alpha = 0f; v.translationY = away; v.visibility = View.VISIBLE }
            v.animate().alpha(1f).translationY(0f).setDuration(200).setInterpolator(ease).withLayer().withEndAction(done).start()
        } else if (v.visibility == View.VISIBLE) v.animate().alpha(0f).translationY(away).setDuration(160).setInterpolator(ease).withLayer().withEndAction { v.visibility = View.GONE; done() }.start()
        else done()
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

    /** The main choice is gold on a phone. On a TV gold is what the remote points at, so there it is only tinted. */
    fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = text(label, 16f, weight = 500).apply {
        val filled = primary && !App.isTv
        setTextColor(swap(if (filled) onAccent else if (primary) accent else cream, onAccent))
        background = states(if (filled) solid() else if (primary) framed(chosen, 0x66F5B70A, 10) else framed(raisedHigh, edge, 10), solid())
        setPadding(dp(22), dp(11), dp(22), dp(11))
        gravity = Gravity.CENTER
        clickable(this, onClick = onClick)
    }

    /** Whatever [lift]s comes towards the viewer when the remote points at it. Lines of a list stay in line. */
    fun clickable(v: View, lift: Boolean = true, onFocus: () -> Unit = {}, onClick: () -> Unit) {
        v.isFocusable = true
        v.isClickable = true
        v.setOnClickListener { onClick() }
        v.setOnFocusChangeListener { view, has ->
            if (has) onFocus()
            if (!lift) return@setOnFocusChangeListener
            // Wide cards grow less, or they would touch their neighbours.
            val to = if (!has) 1f else if (view.width > dp(320)) 1.015f else 1.04f
            view.animate().scaleX(to).scaleY(to).translationZ(if (has) dp(10).toFloat() else 0f).setDuration(160).setInterpolator(ease).start()
        }
    }

    /** A card that holds lines, with hairlines between them. */
    fun group() = column().apply {
        background = surface(18)
        setPadding(dp(5), dp(5), dp(5), dp(5))
        dividerDrawable = GradientDrawable().apply { setColor(edge); setSize(dp(1), maxOf(1, dp(0.75f))) }
        dividerPadding = dp(14)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }

    /** A line that opens something or switches it: icon, title, second line, and a value or a switch on the right. */
    fun line(icon: Int?, title: String, detail: String? = null, value: String? = null, on: Boolean? = null, more: Boolean = on == null,
        onFocus: () -> Unit = {}, onClick: () -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = states(box(Color.TRANSPARENT), lit(13))
        minimumHeight = dp(56)
        setPadding(dp(14), dp(11), dp(14), dp(11))
        // Gold follows the remote: nothing else in a list asks for attention.
        fun picture(id: Int) = ImageView(c).apply { setImageResource(id); imageTintList = swap(soft, accent); isDuplicateParentStateEnabled = true }
        if (icon != null) addView(picture(icon), LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(16) })
        addView(column().apply {
            addView(text(title, 17f, weight = 500, lines = 2))
            if (!detail.isNullOrEmpty()) addView(text(detail, 14f, muted, lines = 3))
        }, share())
        if (value != null) addView(text(value, 16f, weight = 500, lines = 1).apply {
            setTextColor(swap(soft, accent)); isDuplicateParentStateEnabled = true
            setPadding(dp(16), 0, 0, 0)
            maxWidth = dp(if (compact) 150 else 260)
        })
        if (more) addView(picture(R.drawable.ic_next).apply { alpha = .55f }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
        if (on != null) {
            addView(Switch(on), LinearLayout.LayoutParams(dp(44), dp(26)).apply { marginStart = dp(16) })
            contentDescription = listOfNotNull(title, detail, if (on) "On" else "Off").joinToString(". ")
        }
        clickable(this, lift = false, onFocus, onClick)
    }

    private inner class Switch(private val on: Boolean) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onDraw(canvas: Canvas) {
            val h = height.toFloat()
            paint.color = if (on) gold else 0xFF333333.toInt()
            canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
            paint.color = if (on) onAccent else muted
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
            paint.color = 0xFF2A2A2A.toInt()
            canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
            paint.color = gold
            if (value > 0) canvas.drawRoundRect(0f, 0f, maxOf(h, width * value), h, h / 2, h / 2, paint)
        }
    }

    /** What cards lie on: flat, with a hairline around it. */
    fun surface(radius: Number = 14): Drawable = framed(c.getColor(R.color.card), edge, radius)

    /** A card that the remote points at: a gold frame, with its words left as they are. */
    fun lit(radius: Number = 14): Drawable = framed(0xFF202020.toInt(), gold, radius, 2.5f)

    /** A menu line that the remote points at: the soft gold of the open page, with a thin frame. */
    fun aimed(radius: Number = 14): Drawable = framed(chosen, gold, radius, 1.5f)

    /** A button that the remote points at. */
    fun solid(radius: Number = 10): Drawable = box(gold, radius)

    /** The banner on the home screen: words over threads of light that flow by. */
    fun banner(words: LinearLayout): FrameLayout = Clipped(c, dp(if (compact) 18 else 22).toFloat()).apply {
        addView(Backdrop(this@Ui), fill())
        addView(words, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, if (compact) Gravity.BOTTOM else Gravity.CENTER_VERTICAL))
        if (!compact) addView(clock(), FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(26), dp(28), 0) })
        minimumHeight = dp(if (compact) 190 else 182)
    }

    /** Fills a page that has nothing on it yet, says how to change that, and offers to. */
    fun empty(icon: Int, name: String, detail: String, action: View? = null, alive: Boolean = false) = column(
        Emblem(this, icon, alive).apply { layoutParams = LinearLayout.LayoutParams(dp(if (compact) 132 else 168), dp(if (compact) 132 else 168)) },
        display(name, 24f).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)) },
        text(detail, 16f, muted).apply { gravity = Gravity.CENTER; maxWidth = dp(440) }).apply {
        gravity = Gravity.CENTER
        if (action != null) addView(action, hug().apply { topMargin = dp(20) })
        setPadding(dp(16), dp(if (compact) 8 else 24), dp(16), dp(16))
    }

    /** A small rounded label, such as a status. */
    fun chip(s: String, dot: Int) = row(View(c).apply { background = box(dot, 5); layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)) }, text(s, 14f, weight = 500), gap = 9).apply {
        background = framed(0xCC171717.toInt(), 0xFF333333.toInt(), 16)
        setPadding(dp(12), dp(6), dp(14), dp(6))
        layoutParams = hug()
    }

    /** A picture of what something is about, in a small square. Gold means that it is on, or the way to begin. */
    private fun badge(icon: Int, golden: Boolean = false) = ImageView(c).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(if (golden) accent else soft)
        background = box(if (golden) tint else raisedHigh, 11)
        setPadding(dp(9), dp(9), dp(9), dp(9))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** A large card for a place to go: its picture fades into the corner. */
    fun poster(icon: Int, name: String, detail: String? = null, tall: Number = 132, onClick: () -> Unit): FrameLayout = Clipped(c, dp(18).toFloat()).apply {
        fun sheen(from: Int, to: Int, line: Int, width: Number) = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(from, to))
            .apply { cornerRadius = dp(18).toFloat(); setStroke(maxOf(1, dp(width)), line) }
        background = states(sheen(0xFF26210F.toInt(), 0xFF131313.toInt(), edge, 1), sheen(0xFF40340F.toInt(), 0xFF1C1810.toInt(), gold, 2.5f))
        minimumHeight = dp(tall)
        val ghost = dp(tall.toFloat() * .86f)
        if (!compact) addView(icon(icon, 0, accent).apply { alpha = .13f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            FrameLayout.LayoutParams(ghost, ghost, Gravity.END or Gravity.BOTTOM).apply { marginEnd = -ghost / 6; bottomMargin = -ghost / 6 })
        addView(icon(icon, 0, accent), FrameLayout.LayoutParams(dp(28), dp(28)).apply { setMargins(dp(16), dp(16), 0, 0) })
        addView(column(text(name, 17f, weight = 700, lines = 1)).apply { if (!detail.isNullOrEmpty()) addView(text(detail, 13f, muted, lines = 2)) },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(dp(16), dp(52), dp(12), dp(14)) })
        contentDescription = listOfNotNull(name, detail).joinToString(". ")
        clickable(this, onClick = onClick)
    }

    /** Keeps what is inside it within its round corners. */
    private class Clipped(c: Context, private val radius: Float) : FrameLayout(c) {
        private val shape = android.graphics.Path()
        override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) = shape.run { reset(); addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), radius, radius, android.graphics.Path.Direction.CW) }
        override fun dispatchDraw(canvas: Canvas) { canvas.save(); canvas.clipPath(shape); super.dispatchDraw(canvas); canvas.restore() }
    }

    /** A number in a ring, for the steps of a guide. */
    fun step(n: Int) = text(n.toString(), 15f, accent, 700).apply { gravity = Gravity.CENTER; includeFontPadding = false; background = framed(chosen, 0x55F5B70A, 16); layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)) }

    /** A tile that leans like the logo. */
    fun slanted(color: Int): Drawable = ShapeDrawable(PathShape(Path().apply { moveTo(7f, 1f); lineTo(42f, 1f); lineTo(35f, 41f); lineTo(0f, 41f); close() }, 42f, 42f)).apply {
        paint.color = color
        paint.pathEffect = CornerPathEffect(dp(5).toFloat())
    }

    /** A picture on a leaning tile. In a card that the remote points at, it lights up. */
    private fun tile(icon: Int, size: Number, inset: Number) = ImageView(c).apply {
        setImageDrawable(states(c.getDrawable(icon)!!, c.getDrawable(icon)!!.mutate().apply { setTint(onAccent) }))
        background = states(slanted(0xFF332E22.toInt()), slanted(gold))
        isDuplicateParentStateEnabled = true
        setPadding(dp(inset), dp(inset), dp(inset), dp(inset))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** Light falls on a card from the upper left. */
    private fun sheen(from: Int, to: Int, line: Int, width: Number): Drawable = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(from, to))
        .apply { cornerRadius = dp(20).toFloat(); setStroke(maxOf(1, dp(width)), line) }
    private fun glossy() = sheen(0xFF211F1B.toInt(), 0xFF131312.toInt(), edge, 1)
    private fun glowing() = sheen(0xFF4A3A0C.toInt(), 0xFF1B170D.toInt(), gold, 2.5f)

    /** A card about one kind of device. */
    fun device(icon: Int, name: String, detail: String, onClick: () -> Unit) = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = states(glossy(), glowing())
        setPadding(dp(15), dp(18), dp(10), dp(18))
        addView(tile(icon, 50, 12).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(14) })
        addView(column(text(name, 17f, weight = 700, lines = 1), text(detail, 13f, soft, lines = 2)), share())
        contentDescription = "$name. $detail"
        clickable(this, onClick = onClick)
    }

    /** What something is now, large, and below it what it is about. */
    fun stat(icon: Int, value: String, about: String, level: Int? = null) = row(tile(icon, 34, 8), column(text(value, 15f, weight = 700, lines = 1), text(about, 12f, muted, lines = 1)).apply { layoutParams = share() }, gap = 11)
        .apply { minimumHeight = dp(46); if (level != null) addView(Bars(level), LinearLayout.LayoutParams(dp(30), dp(20))) }

    /** How strong something is, from 0 to 4. */
    private inner class Bars(private val level: Int) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bar = Path()
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        override fun onDraw(canvas: Canvas) {
            val step = width / 4f
            val h = height.toFloat()
            for (i in 0..3) {
                paint.color = if (i < level) gold else 0xFF3A3833.toInt()
                val top = h * (.66f - i * .22f)
                val lean = (h - top) * .18f // like the logo
                bar.reset()
                bar.moveTo(i * step + lean, top); bar.lineTo((i + .55f) * step + lean, top); bar.lineTo((i + .55f) * step, h); bar.lineTo(i * step, h); bar.close()
                canvas.drawPath(bar, paint)
            }
        }
    }

    /** The time, in the corner of the banner. */
    private fun clock() = Clock(c).apply { setTextColor(cream); textSize = 22f; typeface = heading(c); includeFontPadding = false }

    private class Clock(c: Context) : TextView(c) {
        private val tick = object : Runnable {
            override fun run() {
                text = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date())
                postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000)
            }
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); tick.run() }
        override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }
    }

    /** A heading above a group of lines or cards. */
    fun section(s: String) = text(s, 15f, soft, 700).apply { setPadding(0, dp(12), 0, dp(2)) }

    /** A card with a heading and lines below it, divided by hairlines. It opens the page that has the rest. */
    fun panel(icon: Int, title: String, lines: List<View>, onClick: () -> Unit) = column().apply {
        background = if (compact) states(surface(), lit()) else states(glossy(), glowing())
        setPadding(dp(18), dp(if (compact) 14 else 17), dp(18), dp(if (compact) 8 else 12))
        addView(row(if (compact) icon(icon, 18, muted) else View(c).apply { background = slanted(gold); layoutParams = LinearLayout.LayoutParams(dp(9), dp(15)) }, text(title, 16f, weight = 700), gap = 10).apply { setPadding(0, 0, 0, dp(5)) }, wide())
        lines.forEachIndexed { i, line ->
            if (i > 0 && compact) addView(View(c).apply { setBackgroundColor(edge) }, LinearLayout.LayoutParams(MATCH_PARENT, maxOf(1, dp(0.75f))))
            addView(line, if (compact) wide() else LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)) // on a TV they share the height
        }
        clickable(this, onClick = onClick)
    }

    /** A line in a panel: a name on the left, what it is now on the right. */
    fun fact(name: String, value: String) = row(text(name, 14f, muted, lines = 1), text(value, 14f, weight = 500, lines = 1).apply { gravity = Gravity.END; layoutParams = share() }, gap = 12)
        .apply { minimumHeight = dp(34) }

    /** A line in a panel about something that happened. */
    fun event(icon: Int, name: String, what: String, ago: String) = row(
        tile(icon, 34, 8),
        column(text(name, 15f, weight = 500, lines = 1), text(what, 12f, muted, lines = 1)).apply { layoutParams = share() }, text(ago, 12f, muted), gap = 11)
        .apply { minimumHeight = dp(46) }

    /** A card with an icon, a name, a line about it, and its value or a switch in the corner. */
    fun tile(icon: Int, name: String, detail: String? = null, value: String? = null, on: Boolean? = null, onClick: () -> Unit) = column().apply {
        background = states(surface(), lit())
        setPadding(dp(16), dp(14), dp(16), dp(14))
        val top = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(badge(icon, golden = on == true), LinearLayout.LayoutParams(dp(38), dp(38)))
        top.addView(text(value.orEmpty(), 15f, soft, 500, lines = 1).apply { gravity = Gravity.END; setPadding(dp(8), 0, 0, 0) }, share())
        if (on != null) top.addView(Switch(on), LinearLayout.LayoutParams(dp(40), dp(24)))
        addView(top, wide())
        addView(text(name, 16f, weight = 700, lines = 1).apply { setPadding(0, dp(10), 0, 0) }, wide())
        if (!detail.isNullOrEmpty()) addView(text(detail, 13f, muted, lines = 2).apply { setPadding(0, dp(1), 0, 0) }, wide())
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
        val m = Qr.squares(content)
        val pixels = IntArray(m.size * m.size) { if (m[it / m.size][it % m.size]) 0xFF0A0A0A.toInt() else 0xFFFFFFFF.toInt() }
        val b = Bitmap.createBitmap(pixels, m.size, m.size, Bitmap.Config.ARGB_8888)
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
