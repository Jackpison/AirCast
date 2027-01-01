package com.aircast.app.ui

import android.view.View
import android.widget.LinearLayout
import com.aircast.app.App

/** One section of the main window. */
abstract class Page(protected val host: MainActivity) {
    protected val ui = host.ui
    protected val app = App.instance
    protected val prefs = app.prefs
    abstract val view: View

    /** Shows the current state again. The remote stays where it is. */
    abstract fun refresh()

    /** Steps back inside the page. False when there is nothing to step back from. */
    open fun back() = false
    open val canGoBack get() = false
    open fun close() = Unit

    /** The parts that rise into place when the page opens. */
    open val body: android.view.ViewGroup? get() = null

    /** Where the remote starts on this page. */
    open val firstFocus: View? get() = view.focusables().firstOrNull()

    /** The name of the page, in the same place on every page. */
    protected fun heading(t: String, detail: String? = null): LinearLayout = ui.column(ui.display(t, if (ui.compact) 30f else 34f), gap = 4).apply {
        if (detail != null) addView(ui.text(detail, 16f, ui.muted))
        setPadding(0, 0, 0, ui.dp(10))
    }

    /** AirCast's name above the first pages of a phone, where there is no menu that shows it. */
    protected fun brand() = ui.row(android.widget.ImageView(host).apply { setImageResource(com.aircast.app.R.drawable.ic_mark); layoutParams = LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)) }, ui.wordmark(20f), gap = 10)
        .apply { setPadding(0, 0, 0, ui.dp(4)) }

    /** The room around words in a banner. On a TV, the light keeps the right half to itself. */
    protected fun LinearLayout.inBanner() = apply { setPadding(ui.dp(if (ui.compact) 22 else 28), ui.dp(20), ui.dp(if (ui.compact) 22 else 250), ui.dp(20)) }

    protected fun LinearLayout.pad() = apply {
        clipToPadding = false; clipChildren = false // focused items grow a little
        val side = ui.dp(if (ui.compact) 20 else 40)
        setPadding(if (ui.compact) side else ui.dp(SideMenu.GAP), ui.dp(28), side, ui.dp(26))
    }
}

/** A page that is one scrolling column. */
abstract class ColumnPage(host: MainActivity) : Page(host) {
    final override val view = Pane(host)
    override val body get() = view.body
    protected abstract fun build(): LinearLayout
    override fun refresh() = view.show(build().pad())

    /** For content that replaces what was there, such as a folder that was opened. */
    protected fun renew() = view.show(build().pad(), fresh = true)
}
