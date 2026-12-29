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

    protected fun heading(t: String) = ui.display(t, if (ui.compact) 30f else 34f).apply { setPadding(0, 0, 0, ui.dp(6)) }

    protected fun LinearLayout.pad() = apply {
        clipToPadding = false; clipChildren = false // focused items grow a little
        val side = ui.dp(if (ui.compact) 20 else 40)
        setPadding(side, ui.dp(if (ui.compact) 28 else 34), side, ui.dp(30))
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
