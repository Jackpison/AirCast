package com.aircast.app.ui

import android.content.Intent
import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.Networks
import com.aircast.app.ProblemReport
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.ReportLink
import com.aircast.core.WebPages

/** A short guide for each kind of device. */
class HelpPage(host: MainActivity, private var topic: String?) : ColumnPage(host) {
    private class Guide(val name: String, val icon: Int, val steps: List<String>, val note: String = "", val short: String? = null)

    override val canGoBack get() = topic != null
    override fun back() = (topic != null).also { if (it) go(null) }
    private fun go(t: String?) { close(); topic = t; renew(); host.focusPage() }

    override fun build(): LinearLayout {
        val guides = guides()
        val g = guides[topic]
        if (g == null) return ui.column(heading("Help", "What are you sharing from?"), gap = 12).apply {
            val (devices, rest) = guides.entries.partition { it.value.short != null }
            addView(ui.grid(devices.map { (key, guide) -> ui.poster(guide.icon, guide.short!!, tall = if (ui.compact) 116 else 140) { go(key) } }, across = 4), Ui.wide())
            addView(ui.section("Good to know"))
            addView(ui.group().apply { rest.forEach { (key, guide) -> addView(ui.line(guide.icon, guide.name) { go(key) }, Ui.wide()) } }, Ui.wide())
            addView(ui.text("AirCast ${com.aircast.app.BuildConfig.VERSION_NAME} is free software under the GNU GPL v3, built on UxPlay, OpenSSL, libplist and Media3. Source code: github.com/Jackpison/AirCast", 14f, ui.muted).apply { setPadding(ui.dp(4), ui.dp(6), 0, 0) })
        }
        val steps = ui.card(gap = 18)
        g.steps.forEachIndexed { i, s ->
            steps.addView(LinearLayout(host).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(ui.step(i + 1))
                addView(ui.text(s, 18f), Ui.share().apply { marginStart = ui.dp(16) })
            })
        }
        val page = ui.column(heading(g.name), gap = 14)
        val address = ReceiverService.webAddress
        val code = topic == "windows" || (topic == "android" && ReceiverService.secureAddress != null)
        if (code && address != null) page.addView(LinearLayout(host).apply {
            orientation = if (ui.compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            addView(steps, if (ui.compact) Ui.wide() else Ui.share())
            addView(ui.qr("http://$address", 200).apply { (layoutParams as LinearLayout.LayoutParams).apply { if (ui.compact) topMargin = ui.dp(16) else marginStart = ui.dp(32) } })
        }, Ui.wide()) else page.addView(steps, Ui.wide())
        if (g.note.isNotEmpty()) page.addView(ui.text(g.note, 15f, ui.muted), Ui.wide())
        if (topic == "trouble") { connection(page); visibleAgain(page); report(page) }
        page.addView(ui.button("Other devices") { go(null) }, Ui.hug())
        return page
    }

    /** Most trouble with the picture is trouble with the Wi-Fi. */
    private fun connection(page: LinearLayout) {
        val n = Networks.find(host)
        page.addView(ui.group().apply {
            addView(ui.line(R.drawable.ic_wifi, if (n == null) "Not connected to a network" else "Connected by ${listOf(n.kind, n.detail).filter(String::isNotEmpty).joinToString(", ")}",
                if (n == null) "Connect this device to your Wi-Fi first" else n.advice, more = false) {}, Ui.wide())
        }, Ui.wide())
    }

    /** What restarting the whole TV would do for AirCast, in two seconds. */
    private fun visibleAgain(page: LinearLayout) {
        if (ReceiverService.running == null) return
        page.addView(ui.group().apply {
            addView(ui.line(R.drawable.ic_tv, if (App.isTv) "Make this TV visible again" else "Make this device visible again",
                "If its name is missing from the list. Ends what is being shared now") {
                ReceiverService.restart(host)
                app.say("Done. Look for “${prefs.name}” again in a few seconds")
            }, Ui.wide())
        }, Ui.wide())
    }

    private var key: String? = null // the page is drawn again whenever something changes, and the code must stay the same

    /** For somebody who helps from afar. A phone can send it on; a TV shows a code that opens it on a phone. */
    private fun report(page: LinearLayout) {
        page.addView(ui.section("Problem report"))
        val card = ui.card(ui.text("If it still does not work, send this to whoever helps you. It holds versions, settings and recent messages. Names, addresses, links and codes are taken out.", 16f, ui.soft), gap = 14)
        val address = ReceiverService.webAddress
        if (!App.isTv) card.addView(ui.row(ui.button("Copy", primary = true) { withReport(::copy) }, ui.button("Send") { withReport(::send) }, gap = 12))
        else if (address != null) {
            val link = address + WebPages.REPORT + (key ?: ReportLink.open().also { key = it })
            val words = ui.column(ui.text("Scan this with a phone on the same Wi-Fi", 20f, weight = 600), ui.text("The report opens there, ready to send. It works while this page is open.", 16f, ui.soft),
                ui.text("Or type $link", 16f, ui.muted), gap = 8)
            card.addView(LinearLayout(host).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(ui.qr("http://$link", 150).apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(28) })
                addView(words, Ui.share())
            }, Ui.wide())
        } else card.addView(ui.text("Connect this TV to Wi-Fi to open the report on a phone.", 16f, ui.muted))
        page.addView(card, Ui.wide())
    }

    override fun close() { key = null; ReportLink.close() }

    private fun withReport(use: (String) -> Unit) = App.background { val r = ProblemReport.write(); App.ui { if (!host.isDestroyed) use(r) } }

    private fun copy(r: String) {
        (app.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("AirCast problem report", r))
        app.say("Copied. Paste it into your message.")
    }

    private fun send(r: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "AirCast problem report").putExtra(Intent.EXTRA_TEXT, r)
        runCatching { host.startActivity(Intent.createChooser(i, "Send the report")) }.onFailure { copy(r) }
    }

    private fun guides(): Map<String, Guide> {
        val name = prefs.name
        val address = ReceiverService.webAddress ?: "the address on the home screen"
        return linkedMapOf(
            "iphone" to Guide("iPhone or iPad", R.drawable.ic_phone, listOf("Connect it to the same Wi-Fi as this device.", "Open Control Centre: swipe down from the top right corner.", "Tap Screen Mirroring, the two overlapping rectangles.", "Choose “$name”."),
                "To send only a video or a song, tap the AirPlay button inside the app instead. Films from services such as Netflix show a black picture when mirrored, because those apps block it.", "iPhone or iPad"),
            "mac" to Guide("Mac", R.drawable.ic_laptop, listOf("Connect it to the same Wi-Fi.", "Open Control Centre in the menu bar.", "Choose Screen Mirroring, then “$name”."), short = "Mac"),
            "android" to Guide("Android phone", R.drawable.ic_android, listOf("Install the AirCast app on the phone, from jackpison.github.io/AirCast", "Open it on the same Wi-Fi and choose “$name”, or scan the code on this screen.", "Allow screen capture on the phone.", "The first time, say yes here."),
                "The phone needs the AirCast app: the Cast button in Android and in Google's apps lists only devices certified by Google, so AirCast cannot appear there. For videos, photos and music, any DLNA app such as BubbleUPnP or VLC can also send to “$name”.", "Android phone"),
            "windows" to Guide("Windows, Chromebook or Linux", R.drawable.ic_laptop, listOf("Open Chrome or Edge.", "Go to $address", "Follow the link. The browser warns about the certificate: choose Advanced, then Proceed. It is this device's own, so no public authority can vouch for it.", "Choose Share screen and pick what to show.", "For sound, switch on “Also share audio” in the window where you pick the screen."), short = "Other computer"),
            "firetv" to Guide("Opening by itself on Fire TV", R.drawable.ic_settings, listOf("On the Fire TV: Settings › My Fire TV › About, press OK on the name seven times, then turn on ADB debugging under Developer options.", "On a computer with adb: adb connect ${Networks.find(host)?.address?.hostAddress ?: "TV-ADDRESS"}", "Then: adb shell appops set ${host.packageName} SYSTEM_ALERT_WINDOW allow", "Turn ADB debugging off again."),
                "Fire TV has no menu for this. Without it, sharing works whenever AirCast is open on the TV."),
            "trouble" to Guide("Something is not working", R.drawable.ic_help, listOf("The name does not appear: check that both devices use the same Wi-Fi, not a guest network, and that no VPN is on.", "The picture stutters: use 5 GHz Wi-Fi, set Frame rate to 30 and Resolution to 1080p, or raise Delay, under Settings › Picture & sound.", "Sound without picture: turn off Hardware decoding under Settings › Picture & sound and try again.", "It stopped working: disconnect, then choose “Make this ${if (App.isTv) "TV" else "device"} visible again” below and connect once more.")),
        )
    }
}
