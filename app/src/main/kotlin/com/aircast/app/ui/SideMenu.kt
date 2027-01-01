package com.aircast.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.FocusFinder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.aircast.app.R
import com.aircast.app.ui.MainActivity.Section

/** The menu beside the pages. Every entry says what is inside. */
@SuppressLint("ViewConstructor")
class SideMenu(private val ui: Ui, sections: List<Section>, private val detail: (Section) -> Pair<String, Boolean>, private val pick: (Section) -> Unit) : FrameLayout(ui.c) {
    private inner class Entry(val section: Section) {
        val picture = ImageView(context).apply { setImageResource(art(section)); setPadding(ui.dp(7), ui.dp(7), ui.dp(7), ui.dp(7)) }
        val mark = View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ui.accent); setStroke(ui.dp(2), context.getColor(R.color.menu)) }; visibility = GONE }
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
            // White follows the remote, gold stays with the open page.
            view.background = when { aimed -> ui.box(ui.cream, 17); here -> ui.box(ui.chosen, 17); else -> null }
            picture.imageTintList = when { aimed -> ColorStateList.valueOf(ui.onAccent); here -> ColorStateList.valueOf(ui.accent); else -> null } // white and gold of its own
            title.setTextColor(if (aimed) ui.onAccent else if (here) ui.accent else ui.cream)
            about.setTextColor(if (aimed) 0xFF5C574C.toInt() else ui.muted)
        }
    }

    private val entries = sections.map(::Entry)
    private var current = sections.first()

    init {
        setBackgroundColor(context.getColor(R.color.menu))
        val list = ui.column(gap = 4).apply { setPadding(ui.dp(12), ui.dp(22), ui.dp(12), ui.dp(16)) }
        list.addView(ui.row(ImageView(context).apply { setImageResource(R.drawable.ic_mark); layoutParams = LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)) }, ui.wordmark(22f), gap = 17)
            .apply { setPadding(ui.dp(11), 0, 0, ui.dp(12)) }, Ui.wide())
        // What people use every day on top. The rest stands at the bottom, below a line.
        fun space() = list.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        entries.forEach {
            if (it.section == Section.HELP) {
                space()
                list.addView(View(context).apply { setBackgroundColor(context.getColor(R.color.edge)) }, LinearLayout.LayoutParams(MATCH_PARENT, ui.dp(1)).apply { marginStart = ui.dp(6); marginEnd = ui.dp(6) })
                space()
            }
            list.addView(it.view, Ui.wide())
        }
        addView(list, Ui.fill())
        refresh()
    }

    private fun art(s: Section) = when (s) {
        Section.HOME, Section.SHARE -> R.drawable.ic_menu_home
        Section.FEATURES -> R.drawable.ic_menu_features
        Section.MEDIA -> R.drawable.ic_menu_media
        Section.RECORDINGS -> R.drawable.ic_menu_recordings
        Section.HELP -> R.drawable.ic_menu_help
        Section.UPDATES -> R.drawable.ic_menu_updates
        Section.SETTINGS -> R.drawable.ic_menu_settings
    }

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

    /** The pages beside it. Set by the [Stage]. */
    internal var leave: () -> View? = { null }

    override fun focusSearch(focused: View, direction: Int): View? = when (direction) {
        FOCUS_RIGHT -> leave() ?: focused
        FOCUS_UP, FOCUS_DOWN -> entries.getOrNull(entries.indexOfFirst { it.view === focused } + if (direction == FOCUS_UP) -1 else 1)?.view ?: focused
        else -> focused
    }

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
        const val WIDTH = 236

        /** Between the menu and the pages. */
        const val GAP = 22
    }
}
