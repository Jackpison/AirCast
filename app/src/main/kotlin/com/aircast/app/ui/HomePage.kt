package com.aircast.app.ui

import android.view.View
import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.NetworkInfo
import com.aircast.app.Networks
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.Updater
import com.aircast.app.media.Hub
import com.aircast.app.media.PictureLimits

/** What to pick on the other device, and whether everything is ready for it. */
class HomePage(host: MainActivity) : ColumnPage(host) {
    init {
        // Asking the video chip what it can do takes a moment the first time.
        if (picture == null) App.background { picture = describePicture(); App.ui { host.refresh() } }
    }

    override fun build(): LinearLayout {
        if (ReceiverService.running == null) return ui.column(heading("Receive on this device"),
            ui.text("Let phones and computers on this network show their screen here.", 17f, ui.muted),
            ui.button("Start receiving", primary = true) { prefs.receiving = true; ReceiverService.start(host); App.later(600) { host.refresh() } }
                .apply { layoutParams = Ui.hug() }, gap = 14)

        val network = Networks.find(host)
        val page = ui.column(hero(network), gap = 12)
        notices(page)
        page.addView(ui.grid(ways(), across = 3), Ui.wide())
        page.addView(ui.grid(facts(network), across = 3), Ui.wide())
        if (ui.compact) page.addView(ui.button("Stop receiving") { prefs.receiving = false; ReceiverService.stop(host); App.later(300) { host.refresh() } }, Ui.wide())
        return page
    }

    /** The name to pick on the other device, large enough to read from the sofa. */
    private fun hero(network: NetworkInfo?): View {
        val ready = network != null && ReceiverService.webAddress != null
        val busy = !Hub.isIdle
        val status = when { busy -> "Playing now"; ready -> "Ready"; network == null -> "No network"; else -> "Starting…" }
        val words = ui.column(ui.chip(status, if (ready) ui.good else ui.danger),
            ui.headline(prefs.name, if (ui.compact) listOf(42f, 34f, 28f) else listOf(54f, 46f, 38f, 32f), if (ui.compact) host.resources.configuration.screenWidthDp - 88 else 292)
                .apply { setPadding(0, ui.dp(14), 0, ui.dp(8)) },
            ui.text(if (network == null) "Connect this device to Wi-Fi to start casting." else "Pick this name on the device\nyou want to share.", 17f, 0xFFD6CFBF.toInt()))
        words.setPadding(ui.dp(28), ui.dp(24), ui.dp(if (ui.compact) 28 else 330), ui.dp(24))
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

    private fun facts(network: NetworkInfo?): List<View> {
        fun fact(icon: Int, name: String, value: String, detail: String?) = ui.card(
            ui.row(ui.icon(icon, 16, ui.muted), ui.text(name, 14f, ui.muted, 500), gap = 8), ui.text(value, 17f, weight = 500, lines = 1),
            ui.text(detail.orEmpty(), 13f, ui.muted, lines = 2), gap = 3).apply { setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14)) }
        val last = app.history.entries().firstOrNull()
        return listOf(
            fact(R.drawable.ic_wifi, "Network", network?.let { listOf(it.kind, it.detail.substringBefore(", ")).filter(String::isNotEmpty).joinToString(" · ") } ?: "Not connected",
                network?.let { n -> listOfNotNull(n.detail.substringAfter(", ", "").ifEmpty { null }, advice(n)).joinToString(". ").ifEmpty { n.address.hostAddress } }),
            fact(R.drawable.ic_tv, "Picture", picture?.first ?: "Checking…", picture?.second),
            fact(R.drawable.ic_phone, "Last connected", last?.name ?: "Nobody yet", last?.let { "${it.what}, ${Features.ago(it.at)}" } ?: "Devices that share here are listed under Features"))
    }

    private fun advice(n: NetworkInfo) = when {
        n.detail.startsWith("2.4") -> "Use 5 GHz Wi-Fi for smoother video"
        n.megabits in 1..59 -> "Weak signal. Move closer to the router"
        n.megabits > 0 -> "Fast enough for smooth video"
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
