package com.aircast.app.ui

import android.view.Gravity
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
        if (!ui.compact) view.background = ui.beam()
        // Asking the video chip what it can do takes a moment the first time.
        if (picture == null) App.background { picture = describePicture(); App.ui { host.refresh() } }
    }

    override fun build(): LinearLayout {
        if (ReceiverService.running == null) return ui.column(heading("Receive on this device"),
            ui.text("Let phones and computers on this network show their screen here.", 17f, ui.muted),
            ui.button("Start receiving", primary = true) { prefs.receiving = true; ReceiverService.start(host); App.later(600) { host.refresh() } }
                .apply { layoutParams = Ui.hug() }, gap = 14)

        val network = Networks.find(host)
        val main = main(network)
        val side = side(network)
        return LinearLayout(host).apply {
            clipChildren = false
            if (ui.compact) {
                orientation = LinearLayout.VERTICAL
                addView(main, Ui.wide()); addView(side, Ui.wide().apply { topMargin = ui.dp(20) })
                addView(ui.button("Stop receiving") { prefs.receiving = false; ReceiverService.stop(host); App.later(300) { host.refresh() } }, Ui.wide().apply { topMargin = ui.dp(20) })
            } else {
                gravity = Gravity.CENTER_VERTICAL
                addView(main, Ui.share(1.75f).apply { marginEnd = ui.dp(36) }); addView(side, Ui.share())
            }
        }
    }

    private fun main(network: NetworkInfo?): LinearLayout {
        val ready = network != null && ReceiverService.webAddress != null
        val busy = !Hub.isIdle
        val main = ui.column(gap = 0)
        main.addView(ui.row(View(host).apply { background = ui.box(if (ready) ui.good else ui.danger, 6); layoutParams = LinearLayout.LayoutParams(ui.dp(10), ui.dp(10)) },
            ui.text(when { busy -> "Playing now"; ready -> "Ready"; network == null -> "No network"; else -> "Starting…" }, 16f, ui.muted, 500), gap = 10))
        main.addView(ui.headline(prefs.name, if (ui.compact) listOf(46f, 38f, 32f) else listOf(68f, 56f, 46f, 38f), if (ui.compact) host.resources.configuration.screenWidthDp - 40 else 470).apply { setPadding(0, ui.dp(10), 0, ui.dp(8)) })
        main.addView(ui.text(if (network == null) "Connect this device to Wi-Fi to start casting." else "Pick this name on the device you want to share.", 19f, ui.muted)
            .apply { setPadding(0, 0, 0, ui.dp(22)) })
        fun gap() = Ui.wide().apply { bottomMargin = ui.dp(12) }
        if (busy) main.addView(ui.button("Back to what's playing", primary = true) { app.show(PlayerActivity::class.java) }, Ui.hug().apply { bottomMargin = ui.dp(16) })
        ReceiverService.problems.takeIf { it.isNotEmpty() }?.let {
            main.addView(ui.text("Not running: ${it.joinToString(", ")}. Another casting app may be using the same port. Close it, then restart AirCast.", 16f, ui.danger), gap())
        }
        when (val u = Updater.state) {
            is Updater.Available -> main.addView(ui.item(R.drawable.ic_update, "AirCast ${u.release.version} is ready", "Press OK to update") { host.update(u.release) }, gap())
            is Updater.Downloading -> main.addView(ui.item(R.drawable.ic_update, "Downloading AirCast ${u.release.version}", null, "${u.percent}%") {}, gap())
            else -> Unit
        }
        fun way(icon: Int, who: String, how: String, topic: String) = ui.item(icon, who, how) { host.open(MainActivity.Section.HELP, topic) }
        main.addView(ui.column(
            way(R.drawable.ic_phone, "iPhone, iPad, Mac", if (prefs.airPlay) "Control Centre › Screen Mirroring" else "AirPlay is switched off in Settings", "iphone"),
            way(R.drawable.ic_phone, "Android", if (prefs.webCast) "Open AirCast on the phone › Share" else "Phone sharing is switched off in Settings", "android"),
            way(R.drawable.ic_tv, "Windows, Chromebook, Mac", if (prefs.webCast) "In a browser, open ${ReceiverService.webAddress ?: "…"}" else "Browser sharing is switched off in Settings", "windows"),
            gap = 8))
        return main
    }

    private fun side(network: NetworkInfo?): LinearLayout {
        fun name(t: String) = ui.text(t, 14f, ui.muted, 500)
        val side = ui.column(gap = 12)
        val link = ui.card(name("Network"), ui.text(network?.let { it.kind + if (it.detail.isNotEmpty()) " · ${it.detail}" else "" } ?: "Not connected", 18f, weight = 500))
        if (network != null) {
            link.addView(ui.text(network.address.hostAddress.orEmpty(), 15f, ui.muted))
            advice(network)?.let { link.addView(ui.text(it, 14f, ui.muted)) }
        }
        side.addView(link, Ui.wide())
        side.addView(ui.card(name("Picture"), ui.text(picture?.first ?: "Checking…", 18f, weight = 500), ui.text(picture?.second.orEmpty(), 14f, ui.muted)), Ui.wide())
        val recent = app.history.entries().take(3)
        if (recent.isNotEmpty()) side.addView(ui.card(name("Recent"), gap = 8).apply {
            recent.forEach { addView(ui.column(ui.text(it.name, 16f, weight = 500, lines = 1), ui.text("${it.what} · ${ago(it.at)}", 13f, ui.muted, lines = 1))) }
        }, Ui.wide())
        return side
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

    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60_000
        return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 1440 -> "${m / 60} h ago"; else -> "${m / 1440} d ago" }
    }

    private companion object { @Volatile var picture: Pair<String, String>? = null }
}
