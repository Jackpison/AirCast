package com.aircast.app.ui

import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.BuildConfig
import com.aircast.app.Updater
import com.aircast.core.Release

/** New versions, and what they bring. A page of its own on a TV, a part of the settings on a phone. */
class UpdatesPage(host: MainActivity) : ColumnPage(host) {
    override fun build(): LinearLayout = ui.column(heading("Updates", LEAD), gap = 10).also(::fill)

    fun fill(page: LinearLayout) {
        val state = Updater.state
        val mine = "AirCast ${BuildConfig.VERSION_NAME}"
        page.addView(ui.group().apply {
            fun row(name: String, detail: String, value: String?, click: () -> Unit) = addView(ui.line(null, name, detail, value, onClick = click), Ui.wide())
            when (state) {
                is Updater.Available -> row("Update available: AirCast ${state.release.version}", "You have ${BuildConfig.VERSION_NAME}", "Install") { host.update(state.release) }
                is Updater.Downloading -> row("Downloading ${state.release.version}", "AirCast closes for a moment when it installs", "${state.percent}%") {}
                Updater.Installing -> row("Installing", HomePage.WAIT, null) {}
                Updater.Checking -> row(mine, "Looking for a newer version…", null) {}
                Updater.UpToDate -> row(mine, "This is the newest version", "Check again") { Updater.check() }
                is Updater.Failed -> row(mine, state.message, "Try again") { state.release?.let(host::update) ?: Updater.check() }
                Updater.Idle -> row(mine, checked(), "Check now") { Updater.check() }
            }
            addView(ui.line(null, "Look for updates every day", "While AirCast is open. It asks before it installs", on = prefs.updateCheck) { prefs.updateCheck = !prefs.updateCheck; host.refresh() }, Ui.wide())
        }, Ui.wide())
        val next = (state as? Updater.Available)?.release
        val changes = next?.changes ?: Release.plain(BuildConfig.CHANGES)
        if (changes.isEmpty()) return
        page.addView(ui.section("What's new in ${next?.version ?: BuildConfig.VERSION_NAME}"))
        page.addView(ui.card(ui.text(if (ui.compact) changes else brief(changes), 15f, ui.soft)), Ui.wide())
    }

    private fun checked(): String {
        val hours = (System.currentTimeMillis() / 3_600_000).toInt() - prefs.updateCheckedAt
        return when { prefs.updateCheckedAt == 0 -> "Not checked yet"; hours < 1 -> "Checked just now"; hours < 24 -> "Checked today"; hours < 48 -> "Checked yesterday"; else -> "Checked ${hours / 24} days ago" }
    }

    /** As many whole lines as fit below the rows on a TV, where text alone cannot be scrolled with the remote. */
    private fun brief(changes: String): String {
        val lines = changes.lines().let { all -> all.filter { it.startsWith("•") }.ifEmpty { all.filter(String::isNotBlank) } }
        var room = if (App.isTv) 9 else 10
        val wide = if (App.isTv) 92 else 56 // letters in a line
        val shown = lines.takeWhile { l -> room -= (l.length + wide - 1) / wide; room >= 0 }
        return shown.joinToString("\n") + if (shown.size < lines.size) "\nMore on github.com/Jackpison/AirCast/releases" else ""
    }

    companion object {
        const val LEAD = "New versions, and what they bring"

        /** What the menu and the settings say about it, and whether it waits for an answer. */
        fun about(): Pair<String, Boolean> = when (val s = Updater.state) {
            is Updater.Available -> "${s.release.version} available" to true
            is Updater.Downloading -> "Downloading, ${s.percent}%" to true
            Updater.Installing -> "Installing" to true
            else -> "Version ${BuildConfig.VERSION_NAME}" to false
        }
    }
}
