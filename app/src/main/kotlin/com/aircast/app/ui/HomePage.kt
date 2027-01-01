package com.aircast.app.ui

import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.BuildConfig
import com.aircast.app.NetworkInfo
import com.aircast.app.Networks
import com.aircast.app.News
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
        val page = ui.column(gap = 12)
        if (ui.compact) page.addView(brand())
        if (ReceiverService.running == null) {
            page.addView(ui.banner(ui.column(ui.display("Receive a screen", 32f),
                ui.text("Show another phone or a computer on this device.", 16f, ui.soft),
                ui.button("Start receiving", primary = true) { prefs.receiving = true; ReceiverService.start(host); App.later(600) { host.refresh() } }
                    .apply { layoutParams = Ui.hug().apply { topMargin = ui.dp(10) } }, gap = 6).inBanner()), Ui.wide())
            page.addView(ui.section("Works with"), Ui.wide())
            page.addView(ways(), Ui.wide())
            return page
        }

        val network = Networks.find(host)
        page.addView(hero(network), Ui.wide())
        notices(page)
        if (ui.compact) page.addView(ui.section("Share from"), Ui.wide())
        page.addView(ways(), Ui.wide())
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
            ui.headline(prefs.name, if (ui.compact) listOf(42f, 34f, 28f) else listOf(58f, 50f, 42f, 34f, 30f), if (ui.compact) host.resources.configuration.screenWidthDp - 88 else 430)
                .apply { setPadding(0, ui.dp(12), 0, ui.dp(6)) },
            ui.text(if (network == null) "Connect this device to Wi-Fi to start casting." else "Pick this name on the device you want to share.", 16f, ui.soft))
        words.inBanner()
        if (busy) words.addView(ui.button("Back to what's playing", primary = true) { app.show(PlayerActivity::class.java) }, Ui.hug().apply { topMargin = ui.dp(14) })
        return ui.banner(words)
    }

    private fun notices(page: LinearLayout) {
        ReceiverService.problems.takeIf { it.isNotEmpty() }?.let {
            page.addView(ui.text("Not running: ${it.joinToString(", ")}. Another casting app may be using the same port. Close it, then restart AirCast.", 16f, ui.danger), Ui.wide())
        }
        if (prefs.unseen && App.isTv && !app.canOpenByItself) page.addView(ui.group().apply {
            addView(ui.line(R.drawable.ic_settings, "AirCast could not open by itself", "A device tried to connect while it was closed. See how to allow it") {
                prefs.unseen = false
                host.allowOpening()
            }, Ui.wide())
        }, Ui.wide())
        when (val u = Updater.state) {
            is Updater.Available -> page.addView(ui.group().apply { addView(ui.line(R.drawable.ic_update, "Update available: AirCast ${u.release.version}", if (App.isTv) "Press OK to install it" else "Tap to install it") { host.update(u.release) }, Ui.wide()) }, Ui.wide())
            is Updater.Downloading -> page.addView(ui.group().apply { addView(ui.line(R.drawable.ic_update, "Downloading AirCast ${u.release.version}", null, "${u.percent}%", more = false) {}, Ui.wide()) }, Ui.wide())
            Updater.Installing -> page.addView(ui.group().apply { addView(ui.line(R.drawable.ic_update, "Installing the update", WAIT, more = false) {}, Ui.wide()) }, Ui.wide())
            is Updater.Failed -> u.release?.let { r ->
                page.addView(ui.group().apply { addView(ui.line(R.drawable.ic_update, "AirCast ${r.version} was not installed", u.message) { host.update(r) }, Ui.wide()) }, Ui.wide())
            }
            else -> host.news()?.let { page.addView(it, Ui.wide()) }
        }
    }

    private fun ways(): View {
        fun way(icon: Int, who: String, on: Boolean, how: String, topic: String): View {
            val detail = if (on) how else "Switched off in Settings"
            val open = { host.open(MainActivity.Section.HELP, topic) }
            return if (ui.compact) ui.line(icon, who, detail.replace("\n", " "), onClick = open) else ui.device(bold(icon), who, detail, open)
        }
        val all = listOf(
            way(R.drawable.ic_phone, "iPhone & Mac", prefs.airPlay, "Control Centre,\nScreen Mirroring", "iphone"),
            way(R.drawable.ic_android, "Android phone", prefs.webCast, "AirCast app,\nShare", "android"),
            way(R.drawable.ic_laptop, "Computer", prefs.webCast, if (ReceiverService.webAddress == null) "Chrome or Edge,\nnothing to install" else "In a browser\n${ReceiverService.webAddress}", "windows"))
        return if (ui.compact) ui.group().apply { all.forEach { addView(it, Ui.wide()) } } else ui.grid(all, across = 3)
    }

    private fun bold(icon: Int) = when (icon) {
        R.drawable.ic_android -> R.drawable.ic_bold_android
        R.drawable.ic_laptop -> R.drawable.ic_bold_laptop
        R.drawable.ic_movie -> R.drawable.ic_menu_media
        else -> R.drawable.ic_bold_phone
    }

    /** Who shared here last. */
    private fun recent(): View {
        val last = app.history.entries().take(3)
        return ui.panel(R.drawable.ic_history, "Recent", if (last.isEmpty()) listOf(ui.text("Nothing yet. Devices that share here show up in this list.", 14f, ui.muted).apply { setPadding(0, ui.dp(6), 0, ui.dp(10)) })
            else last.map { ui.event(bold(glyph(it.name, it.what)), it.name, it.what, Features.ago(it.at)) }) { host.open(MainActivity.Section.FEATURES) }
    }

    private fun glyph(name: String, what: String) = when {
        "mirror" !in what.lowercase() -> R.drawable.ic_movie
        "android" in what.lowercase() -> R.drawable.ic_android
        listOf("mac", "windows", "laptop", "browser", "chrome", "linux").any { it in "$name $what".lowercase() } -> R.drawable.ic_laptop
        else -> R.drawable.ic_phone
    }

    /** How well this device is set up for it. */
    private fun device(network: NetworkInfo?) = if (ui.compact) facts(network) else ui.panel(R.drawable.ic_tv, if (App.isTv) "This TV" else "This device", listOf(
        network?.let { n -> ui.stat(R.drawable.ic_bold_wifi, listOf(n.kind, n.detail.substringBefore(", ")).filter(String::isNotEmpty).joinToString(" · "), if (n.megabits > 0) listOfNotNull("${n.megabits} Mbps", advice(n)?.replaceFirstChar(Char::lowercase)).joinToString(", ") else "Connected", level(n)) }
            ?: ui.stat(R.drawable.ic_bold_wifi, "Not connected", "Network"),
        ui.stat(R.drawable.ic_bold_image, best()?.removePrefix("Up to ") ?: "Checking…", "Best picture"),
        ui.stat(R.drawable.ic_bold_lock, newDevices(), "New devices"))) { host.open(MainActivity.Section.SETTINGS) }

    private fun best() = picture?.first?.replace("60 fps", "${prefs.fps} fps")

    private fun level(n: NetworkInfo) = when { n.megabits <= 0 -> null; n.megabits < 60 -> 1; n.detail.startsWith("2.4") -> 2; n.megabits < 200 -> 3; else -> 4 }

    private fun newDevices() = when (prefs.accessMode) { AccessMode.ASK -> "Ask first"; AccessMode.PIN -> "Need a PIN"; AccessMode.OPEN -> "Always allowed" }

    private fun facts(network: NetworkInfo?) = ui.panel(if (App.isTv) R.drawable.ic_tv else R.drawable.ic_phone, if (App.isTv) "This TV" else "This device", listOfNotNull(
        ui.fact("Network", network?.let { listOf(it.kind, it.detail.replace(", ", " · ")).filter(String::isNotEmpty).joinToString(" · ") } ?: "Not connected"),
        network?.let { n -> advice(n)?.let { ui.fact("Signal", it) } },
        ui.fact("Picture", best() ?: "Checking…"),
        ui.fact("New devices", newDevices()))) { host.open(MainActivity.Section.SETTINGS) }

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

    companion object {
        @Volatile private var picture: Pair<String, String>? = null
        const val WAIT = "This can take a minute or two. Say yes when Android asks"
    }
}
