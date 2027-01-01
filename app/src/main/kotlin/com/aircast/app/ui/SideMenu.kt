package com.aircast.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.FocusFinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aircast.app.R
import com.aircast.app.ui.MainActivity.Section

/**
 * The menu beside the pages. On a TV only its pictures show, until the remote moves onto it: then it opens over the page,
 * and every entry says what is inside. With a touch screen it is [pinned] open.
 *
 * Everything keeps its size while it opens. Only see-through layers move, which a small TV stick can do smoothly.
 */
@SuppressLint("ViewConstructor")
class SideMenu(private val ui: Ui, sections: List<Section>, private val pinned: Boolean, private val detail: (Section) -> Pair<String, Boolean>,
    private val pick: (Section) -> Unit) : FrameLayout(ui.c), ViewTreeObserver.OnGlobalFocusChangeListener {
    private inner class Entry(val section: Section) {
        val picture = ImageView(context).apply { setImageResource(section.icon); setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10)) }
        val mark = View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ui.accent); setStroke(ui.dp(2), ui.ground) }; visibility = GONE }
        val title = ui.text(section.title, 16f, weight = 700, lines = 1)
        val about = ui.text("", 13f, ui.muted, lines = 1)
        val words = ui.column(title, about)
        val view = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(6), ui.dp(5), ui.dp(10), ui.dp(5))
            contentDescription = section.title
            addView(FrameLayout(context).apply {
                addView(picture, LayoutParams(ui.dp(42), ui.dp(42)))
                addView(mark, LayoutParams(ui.dp(13), ui.dp(13), Gravity.TOP or Gravity.END))
            }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply { marginEnd = ui.dp(14) })
            addView(words, Ui.share())
            isFocusable = true; isClickable = true
            setOnClickListener { pick(section) }
            setOnFocusChangeListener { _, _ -> paint() }
        }

        fun paint() {
            val here = section == current
            val aimed = view.isFocused
            view.isSelected = here // also what screen readers say
            view.background = if (aimed) ui.box(ui.cream, 17) else null
            // Closed, the open page is the gold square. Opened, white follows the remote and gold stays with the page.
            val solid = here && !isOpen
            picture.background = when { solid -> ui.solid(13); aimed -> ui.box(ui.ground, 13); isOpen -> ui.box(ui.raisedHigh, 13); else -> null }
            picture.imageTintList = ColorStateList.valueOf(when { solid -> ui.onAccent; here || aimed -> ui.accent; else -> ui.soft })
            title.setTextColor(if (aimed) ui.onAccent else if (here) ui.accent else ui.cream)
            about.setTextColor(if (aimed) 0xFF5C574C.toInt() else ui.muted)
        }
    }

    private val shade = View(context).apply {
        background = if (pinned) ui.box(context.getColor(R.color.menu), 0) else GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(ui.ground, ui.ground, 0xD80A0A0A.toInt(), 0x990A0A0A.toInt(), 0x800A0A0A.toInt()))
        alpha = if (pinned) 1f else 0f
    }
    private val name = ui.wordmark(22f)
    private val entries = sections.map(::Entry)
    private var current = sections.first()
    var isOpen = pinned; private set

    init {
        addView(shade, if (pinned) LayoutParams(ui.dp(OPEN), MATCH_PARENT) else Ui.fill())
        val list = ui.column(gap = 4).apply { setPadding(ui.dp(12), ui.dp(22), ui.dp(12), ui.dp(16)) }
        list.addView(ui.row(ImageView(context).apply { setImageResource(R.drawable.ic_mark); layoutParams = LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)) }, name, gap = 17)
            .apply { setPadding(ui.dp(11), 0, 0, ui.dp(12)) }, Ui.wide())
        // What people use every day on top. The rest stands at the bottom, below a line.
        fun space() = list.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        entries.forEach {
            if (it.section == Section.HELP) {
                space()
                list.addView(View(context).apply { setBackgroundColor(context.getColor(R.color.edge)) }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(1)).apply { marginStart = ui.dp(6) })
                space()
            }
            list.addView(it.view, Ui.wide())
        }
        addView(list, LayoutParams(ui.dp(OPEN), MATCH_PARENT))
        if (!pinned) moving().forEach { it.alpha = 0f; it.translationX = -ui.dp(SLIDE).toFloat() }
        refresh()
    }

    private fun moving() = entries.map { it.words } + name

    fun show(section: Section) { current = section; refresh() }

    /** Says again what is inside each section. */
    fun refresh() = entries.forEach {
        val (text, news) = detail(it.section)
        if (it.about.text.toString() != text) it.about.text = text
        it.mark.visibility = if (news && it.section != current) VISIBLE else GONE
        it.paint()
    }

    /** Puts the remote on the open page's entry. */
    fun enter() = entries.first { it.section == current }.view.requestFocus()

    private fun turn(open: Boolean) {
        if (pinned || open == isOpen) return
        isOpen = open
        entries.forEach { it.paint() }
        shade.animate().alpha(if (open) 1f else 0f).setDuration(if (open) 200 else 150).withLayer().start()
        moving().forEach { v ->
            v.animate().alpha(if (open) 1f else 0f).translationX(if (open) 0f else -ui.dp(SLIDE).toFloat()).setDuration(if (open) 200 else 120).withLayer().start()
        }
    }

    override fun onGlobalFocusChanged(old: View?, now: View?) { if (now != null) turn(hasFocus()) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnGlobalFocusChangeListener(this) }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalFocusChangeListener(this); super.onDetachedFromWindow() }

    /** The pages beside it. Set by the [Stage]. */
    internal var leave: () -> View? = { null }

    override fun focusSearch(focused: View, direction: Int): View? = when (direction) {
        FOCUS_RIGHT -> leave() ?: focused
        FOCUS_UP, FOCUS_DOWN -> entries.getOrNull(entries.indexOfFirst { it.view === focused } + if (direction == FOCUS_UP) -1 else 1)?.view ?: focused
        else -> focused
    }

    /** Closed, it lies invisibly over the left side of the page, which has to hear a mouse or a finger itself. */
    private fun isMine(e: MotionEvent) = e.x < ui.dp(if (isOpen) OPEN else CLOSED)
    override fun dispatchTouchEvent(e: MotionEvent) = isMine(e) && super.dispatchTouchEvent(e)
    override fun dispatchGenericMotionEvent(e: MotionEvent) = isMine(e) && super.dispatchGenericMotionEvent(e)

    /** Where the pages are shown. The remote leaves it only to the left, and comes back to where it was. */
    class Stage(c: Context, private val menu: SideMenu, private val first: () -> View?) : FrameLayout(c) {
        private var last: View? = null

        init { menu.leave = { last?.takeIf { it.isAttachedToWindow && it.isShown && it.isFocusable } ?: first() } }

        override fun requestChildFocus(child: View?, focused: View?) { super.requestChildFocus(child, focused); last = focused }

        override fun focusSearch(focused: View, direction: Int): View? {
            val next = FocusFinder.getInstance().findNextFocus(this, focused, direction)
            val sideways = direction == FOCUS_LEFT || direction == FOCUS_RIGHT
            // Android would also jump from a wide line to something further up or down.
            if (next != null && (!sideways || focused.nextFocusLeftId == next.id && next.id != NO_ID || level(focused, next))) return next
            return if (direction == FOCUS_LEFT) menu.entries.first { it.section == menu.current }.view else focused
        }

        private fun level(a: View, b: View): Boolean {
            fun span(v: View) = android.graphics.Rect(0, 0, v.width, v.height).also { offsetDescendantRectToMyCoords(v, it) }
            val one = span(a); val two = span(b)
            return one.top < two.bottom && two.top < one.bottom
        }
    }

    companion object {
        /** How much room the menu takes from the pages. */
        const val CLOSED = 78
        const val OPEN = 276
        /** Between the menu and the pages. */
        const val GAP = 22
        private const val SLIDE = 14
    }
}
