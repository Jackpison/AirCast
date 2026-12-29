package com.aircast.app.ui

import android.widget.LinearLayout
import com.aircast.app.Networks
import com.aircast.app.R
import com.aircast.app.ReceiverService

/** A short guide for each kind of device. */
class HelpPage(host: MainActivity, private var topic: String?) : ColumnPage(host) {
    private class Guide(val name: String, val icon: Int, val steps: List<String>, val note: String = "", val short: String? = null)

    override val canGoBack get() = topic != null
    override fun back() = (topic != null).also { if (it) go(null) }
    private fun go(t: String?) { topic = t; renew(); host.focusPage() }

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
        if (topic == "windows" && address != null) page.addView(LinearLayout(host).apply {
            orientation = if (ui.compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            addView(steps, if (ui.compact) Ui.wide() else Ui.share())
            addView(ui.qr("http://$address", 200).apply { (layoutParams as LinearLayout.LayoutParams).apply { if (ui.compact) topMargin = ui.dp(16) else marginStart = ui.dp(32) } })
        }, Ui.wide()) else page.addView(steps, Ui.wide())
        if (g.note.isNotEmpty()) page.addView(ui.text(g.note, 15f, ui.muted), Ui.wide())
        page.addView(ui.button("Other devices") { go(null) }, Ui.hug())
        return page
    }

    private fun guides(): Map<String, Guide> {
        val name = prefs.name
        val address = ReceiverService.webAddress ?: "the address on the home screen"
        return linkedMapOf(
            "iphone" to Guide("iPhone or iPad", R.drawable.ic_phone, listOf("Connect it to the same Wi-Fi as this device.", "Open Control Centre: swipe down from the top right corner.", "Tap Screen Mirroring, the two overlapping rectangles.", "Choose “$name”."),
                "To send only a video or a song, tap the AirPlay button inside the app instead. Films from services such as Netflix show a black picture when mirrored, because those apps block it.", "iPhone or iPad"),
            "mac" to Guide("Mac", R.drawable.ic_laptop, listOf("Connect it to the same Wi-Fi.", "Open Control Centre in the menu bar.", "Choose Screen Mirroring, then “$name”."), short = "Mac"),
            "android" to Guide("Android phone", R.drawable.ic_android, listOf("Install the same AirCast app on the phone.", "Open it and stay on Share.", "Choose “$name”, then allow screen capture.", "The first time, say yes on the TV."),
                "The phone needs the AirCast app: the Cast button in Android and in Google's apps lists only devices certified by Google, so AirCast cannot appear there. For videos, photos and music, any DLNA app such as BubbleUPnP or VLC can also send to “$name”.", "Android phone"),
            "windows" to Guide("Windows, Chromebook or Linux", R.drawable.ic_laptop, listOf("Open Chrome or Edge.", "Go to $address", "Follow the link. The browser warns about the certificate: choose Advanced, then Proceed. It is this device's own, so no public authority can vouch for it.", "Choose Share screen and pick what to show.", "For sound, switch on “Also share audio” in the window where you pick the screen."), short = "Other computer"),
            "firetv" to Guide("Opening by itself on Fire TV", R.drawable.ic_settings, listOf("On the Fire TV: Settings › My Fire TV › About, press OK on the name seven times, then turn on ADB debugging under Developer options.", "On a computer with adb: adb connect ${Networks.find(host)?.address?.hostAddress ?: "TV-ADDRESS"}", "Then: adb shell appops set com.aircast.app SYSTEM_ALERT_WINDOW allow", "Turn ADB debugging off again."),
                "Without this, casting works whenever AirCast is open on the TV."),
            "trouble" to Guide("Something is not working", R.drawable.ic_help, listOf("The name does not appear: check that both devices use the same Wi-Fi, not a guest network, and that no VPN is on.", "The picture stutters: use 5 GHz Wi-Fi, set Resolution to 1080p, or raise Delay, under Settings › Picture & sound.", "Sound without picture: turn off Hardware decoding under Settings › Picture & sound and try again.", "It stopped working: disconnect, close AirCast and open it again.")),
        )
    }
}
