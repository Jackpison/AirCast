package com.aircast.app.ui

import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.NetworkInfo
import com.aircast.app.Networks
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.Updater
import com.aircast.app.media.Hub
import com.aircast.app.media.PictureLimits
import com.aircast.core.AccessMode

/** What to pick on the other device, and whether everything is ready for it. */
class HomePage(host: MainActivity) : ColumnPage(host) {
    init {
        // Asking the video chip what it can do takes a moment the first time.
        if (picture == null) App.background { picture = describePicture(); App.ui { host.refresh() } }
    }

    override fun build(): LinearLayout {
        if (ReceiverService.running == null) return ui.column(ui.banner(ui.column(ui.display("Receive on this device", 32f),
            ui.text("Let phones and computers on this network show their screen here.", 17f, SOFT),
            ui.button("Start receiving", primary = true) { prefs.receiving = true; ReceiverService.start(host); App.later(600) { host.refresh() } }
                .apply { layoutParams = Ui.hug().apply { topMargin = ui.dp(8) } }, gap = 8).inBanner()))

        val network = Networks.find(host)
        val page = ui.column(hero(network), gap = 12)
        notices(page)
        page.addView(ui.section("Share from"), Ui.wide())
        if (ui.compact) ways().forEach { page.addView(it, Ui.wide()) } else page.addView(ui.grid(ways(), across = 3), Ui.wide())
        val panels = listOf(recent(), device(network))
        if (ui.compact) panels.forEach { page.addView(it, Ui.wide()) }
        else page.addView(ui.row(gap = 12).apply { panels.forEachIndexed { i, p -> addView(p, LinearLayout.LayoutParams(0, MATCH_PARENT, if (i == 0) 1.12f else 1f)) } }, Ui.wide())
        if (ui.compact) page.addView(ui.button("Stop receiving") { prefs.receiving = false; ReceiverService.stop(host); App.later(300) { host.refresh() } }, Ui.wide())
        return page
    }

    /** The name to pick on the other device, large enough to read from the sofa. */
    private fun hero(network: NetworkInfo?): View {
        val ready = network != null && ReceiverService.webAddress != null
        val busy = !Hub.isIdle
        val status = when { busy -> "Playing now"; ready -> "Ready"; network == null -> "No network"; else -> "Starting…" }
        val words = ui.column(ui.chip(status, if (ready) ui.good else ui.danger),
            ui.headline(prefs.name, if (ui.compact) listOf(42f, 34f, 28f) else listOf(46f, 40f, 34f, 30f), if (ui.compact) host.resources.configuration.screenWidthDp - 88 else 390)
                .apply { setPadding(0, ui.dp(12), 0, ui.dp(6)) },
            ui.text(if (network == null) "Connect this device to Wi-Fi to start casting." else "Pick this name on the device you want to share.", 16f, SOFT))
        words.inBanner()
        if (busy) words.addView(ui.button("Back to what's playing", primary = true) { app.show(PlayerActivity::class.java) }, Ui.hug().apply { topMargin = ui.dp(14) })
        return ui.banner(words)
    }

    private fun notices(page: LinearLayout) {
        ReceiverService.problems.takeIf { it.isNotEmpty() }?.let {
            page.addView(ui.text("Not running: ${it.joinToString(", ")}. Another casting app may be using the same port. Close it, then restart AirCast.", 16f, ui.danger), Ui.wide())
        }
        when (val u = Updater.state) {
            is Updater.Available -> page.addView(ui.item(R.drawable.ic_update, "AirCast ${u.release.version} is ready", "Press OK to update") { host.update(u.release) }, Ui.wide())
            is Updater.Downloading -> page.addView(ui.item(R.drawable.ic_update, "Downloading AirCast ${u.release.version}", null, "${u.percent}%") {}, Ui.wide())
            else -> Unit
        }
    }

    private fun ways(): List<View> {
        fun way(icon: Int, who: String, on: Boolean, how: String, topic: String) =
            ui.device(icon, who, if (on) how else "Switched off in Settings") { host.open(MainActivity.Section.HELP, topic) }
        return listOf(
            way(R.drawable.ic_phone, "iPhone & Mac", prefs.airPlay, "Control Centre,\nScreen Mirroring", "iphone"),
            way(R.drawable.ic_android, "Android phone", prefs.webCast, "AirCast app,\nShare", "android"),
            way(R.drawable.ic_laptop, "Computer", prefs.webCast, "In a browser\n${ReceiverService.webAddress ?: "…"}", "windows"))
    }

    /** Who shared here last. */
    private fun recent(): View {
        val last = app.history.entries().take(3)
        return ui.panel(R.drawable.ic_swap, "Recent", if (last.isEmpty()) listOf(ui.text("Nothing yet. Devices that share here show up in this list.", 14f, ui.muted).apply { setPadding(0, ui.dp(6), 0, ui.dp(10)) })
            else last.map { ui.event(glyph(it.name, it.what), it.name, it.what, Features.ago(it.at)) }) { host.open(MainActivity.Section.FEATURES) }
    }

    private fun glyph(name: String, what: String) = when {
        "mirror" !in what.lowercase() -> R.drawable.ic_movie
        listOf("mac", "windows", "laptop", "browser", "chrome", "linux").any { it in "$name $what".lowercase() } -> R.drawable.ic_laptop
        else -> R.drawable.ic_phone
    }

    /** How well this device is set up for it. */
    private fun device(network: NetworkInfo?) = ui.panel(if (App.isTv) R.drawable.ic_tv else R.drawable.ic_phone, if (App.isTv) "This TV" else "This device", listOfNotNull(
        ui.fact("Network", network?.let { listOf(it.kind, it.detail.replace(", ", " · ")).filter(String::isNotEmpty).joinToString(" · ") } ?: "Not connected"),
        network?.let { n -> advice(n)?.let { ui.fact("Signal", it) } },
        ui.fact("Picture", picture?.first ?: "Checking…"),
        ui.fact("New devices", when (prefs.accessMode) { AccessMode.ASK -> "Ask first"; AccessMode.PIN -> "Need a PIN"; AccessMode.OPEN -> "Always allowed" }))) { host.open(MainActivity.Section.SETTINGS) }

    private fun advice(n: NetworkInfo) = when {
        n.detail.startsWith("2.4") -> "5 GHz would be smoother"
        n.megabits in 1..59 -> "Weak, move it closer"
        n.megabits > 0 -> "Fast enough for video"
        else -> null
    }

    private fun describePicture(): Pair<String, String> {
        val chip = if (prefs.hardware) PictureLimits.chip else 0
        val apple = PictureLimits.airPlayHeight(app)
        return when {
            !prefs.hardware -> "Up to 1080p" to "Hardware decoding is off in Settings"
            chip == 0 -> "Up to 1080p" to "No video chip found, so it may stutter"
            apple >= 2160 -> "Up to 4K at 60 fps" to "From devices that can send 4K"
            chip >= 2160 && PictureLimits.screen(app) < 2160 -> "Up to 1080p at 60 fps" to "4K needs a 4K TV, set to a 4K picture"
            chip >= 2160 -> "Up to ${PictureLimits.label(apple)} at 60 fps" to "4K starts on 5 GHz Wi-Fi or a cable"
            else -> "Up to ${PictureLimits.label(minOf(chip, 1080))} at 60 fps" to "Decoded by the video chip"
        }
    }

    private companion object { @Volatile var picture: Pair<String, String>? = null }
}
