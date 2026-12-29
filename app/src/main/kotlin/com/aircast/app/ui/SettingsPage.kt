package com.aircast.app.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.BuildConfig
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.Updater
import com.aircast.app.media.PictureLimits
import com.aircast.app.media.SurfaceEncoder
import com.aircast.core.AccessMode

/** All settings: groups beside their contents on a TV, one list on a phone. */
class SettingsPage(host: MainActivity) : Page(host) {
    private inner class Group(val name: String, val icon: Int, val fill: LinearLayout.() -> Unit) { val id = View.generateViewId() }

    private val groups = listOf(
        Group("This device", R.drawable.ic_tv) { device() },
        Group("Ways to connect", R.drawable.ic_swap) { connections() },
        Group("Who can connect", R.drawable.ic_phone) { access() },
        Group("Picture", R.drawable.ic_image) { picture() },
        Group("Recording", R.drawable.ic_record) { recording() },
        Group("Running", R.drawable.ic_settings) { running() },
        Group("Updates and about", R.drawable.ic_update) { about() },
    )
    private var group = groups.first()
    private val pane = Pane(host)
    override val view: View = if (ui.compact) pane else LinearLayout(host).apply {
        val menu = ui.column(heading("Settings"), gap = 4)
        groups.forEach { g -> menu.addView(ui.item(g.icon, g.name, quiet = true, onFocus = { select(g) }) { select(g); pane.focusables().firstOrNull()?.requestFocus() }.apply { id = g.id }, Ui.wide()) }
        menu.setPadding(ui.dp(32), ui.dp(34), ui.dp(8), ui.dp(24))
        clipChildren = false
        addView(Pane(host).apply { show(menu) }, LinearLayout.LayoutParams(ui.dp(316), MATCH_PARENT))
        addView(pane, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
    }

    init { mark() }

    private fun select(g: Group) { if (g !== group) { group = g; mark(); fill(fresh = true) } }

    /** Keeps the open group visible while the remote is on its contents. */
    private fun mark() = groups.forEach { g ->
        view.findViewById<View>(g.id)?.background = ui.states(ui.box(if (g === group) ui.raisedHigh else Color.TRANSPARENT), ui.box(ui.cream))
    }

    override fun refresh() = fill(fresh = false)

    private fun fill(fresh: Boolean) {
        if (ui.compact) {
            val page = ui.column(heading("Settings"), gap = 8)
            groups.forEach { page.addView(ui.label(it.name)); it.fill(page) }
            pane.show(page.pad(), fresh)
            return
        }
        val page = ui.column(gap = 8)
        group.fill(page)
        page.setPadding(ui.dp(20), ui.dp(40), ui.dp(40), ui.dp(30))
        // Going left leads back to the group these belong to, not to whichever is nearest.
        page.getTouchables().forEach { it.nextFocusLeftId = group.id }
        pane.show(page, fresh)
    }

    // --- Rows ---

    private fun LinearLayout.toggle(name: String, detail: String, on: Boolean, set: (Boolean) -> Unit) =
        addView(ui.item(null, name, detail, on = on) { set(!on); host.refresh() }, Ui.wide())

    private fun LinearLayout.row(name: String, detail: String?, value: String?, click: () -> Unit) = addView(ui.item(null, name, detail, value, onClick = click), Ui.wide())

    private fun <T> LinearLayout.pick(name: String, detail: String?, options: List<T>, current: T, label: (T) -> Sheet.Option, set: (T) -> Unit) =
        row(name, detail, label(current).label) { host.sheet.choose(name, options, current, label) { set(it); host.refresh() } }

    /** Settings that other devices notice need the receivers to start again. */
    private fun apply(change: () -> Unit) { change(); ReceiverService.restart(host) }

    // --- Groups ---

    private fun LinearLayout.device() {
        row("Name", "What others see when they look for this device", prefs.name) {
            host.sheet.ask("Name", prefs.name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, "For example Living room.", maxLength = 40) { v -> apply { prefs.name = v }; host.refresh() }
        }
        toggle("Show the protocol in the name", "For example “${prefs.name} (AirPlay)”", prefs.showProtocol) { apply { prefs.showProtocol = it } }
    }

    private fun LinearLayout.connections() {
        toggle("AirPlay", "iPhone, iPad and Mac", prefs.airPlay) { apply { prefs.airPlay = it } }
        toggle("AirCast app and browsers", "Android, Windows, ChromeOS and other AirCast TVs", prefs.webCast) { apply { prefs.webCast = it } }
        toggle("DLNA", "Videos, music and photos from media apps", prefs.dlna) { apply { prefs.dlna = it } }
    }

    private fun LinearLayout.access() {
        pick("New devices", "Choose PIN if people you don't know use this network", listOf(AccessMode.ASK, AccessMode.PIN, AccessMode.OPEN), prefs.accessMode, {
            when (it) {
                AccessMode.ASK -> Sheet.Option("Ask me", "You approve each device once with the remote")
                AccessMode.PIN -> Sheet.Option("PIN", "Safest. Each device enters a PIN from the TV once")
                AccessMode.OPEN -> Sheet.Option("Allow all", "Anyone on this network can cast without asking")
            }
        }) { apply { prefs.accessMode = it } }
        val known = app.access.devices()
        row("Remembered devices", "These connect without asking", known.size.toString()) {
            if (known.isEmpty()) { app.say("No devices yet"); return@row }
            val sheet = host.sheet.options("Remembered devices", "Choose one to forget it. It has to ask again next time.")
            known.forEach { d -> sheet.add(Sheet.Option(d.name, icon = R.drawable.ic_phone)) { app.access.forget(d.id); host.refresh() } }
            sheet.add(Sheet.Option("Forget all", icon = R.drawable.ic_stop)) { app.access.forgetAll(); host.refresh() }
        }
    }

    private fun LinearLayout.picture() {
        pick("iPhone and Mac resolution", "Automatic uses 4K when the TV, its video chip and the network can do it", listOf(0, 720, 1080, 1440, 2160), prefs.resolution, {
            when (it) {
                0 -> Sheet.Option("Automatic", "The best this TV and network can do")
                2160 -> Sheet.Option("4K", "Newer iPhones, iPads and Macs; needs fast Wi-Fi")
                else -> Sheet.Option(PictureLimits.label(it))
            }
        }) { apply { prefs.resolution = it } }
        toggle("HEVC", "Needed for anything above 1080p from Apple devices", prefs.hevc) { apply { prefs.hevc = it } }
        pick("Delay", "Raise it if the picture or sound stutters, lower it for games", listOf(40, 70, 100, 150, 250, 400), prefs.delayMs, {
            Sheet.Option("$it ms", when (it) { 40 -> "For games"; 100 -> "Balanced"; 400 -> "For weak Wi-Fi"; else -> null })
        }) { prefs.delayMs = it }
        toggle("Fill the screen", "Crops the picture instead of showing black bars", prefs.fill) { prefs.fill = it }
        toggle("Hardware decoding", "Keep this on unless the picture is damaged", prefs.hardware) { apply { prefs.hardware = it } }
        pick("Screens at once", "How many devices can share side by side", listOf(1, 2, 3, 4), prefs.maxScreens, { Sheet.Option("$it") }) { prefs.maxScreens = it }
        toggle("Show connection speed", "For a few seconds when a screen appears", prefs.showSpeed) { prefs.showSpeed = it }
    }

    private fun LinearLayout.recording() {
        row("Recording quality", "Higher makes larger files", PictureLimits.label(prefs.recordHeight)) {
            host.sheet.choose("Recording quality", listOf(480, 720, 1080, 2160).filter { it <= maxOf(1080, SurfaceEncoder.limit) }, prefs.recordHeight,
                { Sheet.Option(PictureLimits.label(it)) }) { prefs.recordHeight = it; host.refresh() }
        }
        row("Recordings", "Play, copy or delete them under Media", null) { host.open(MainActivity.Section.MEDIA) }
    }

    private fun LinearLayout.running() {
        toggle("Stay ready in the background", "Receive while other apps are open", prefs.background) { prefs.background = it }
        toggle("Start with the device", "Ready as soon as the TV is on", prefs.startOnBoot) { prefs.startOnBoot = it }
        toggle("Keep music playing", "When you leave the player", prefs.keepPlaying) { prefs.keepPlaying = it }
        if (Build.VERSION.SDK_INT >= 29 && !Settings.canDrawOverlays(host)) row("Open by itself over other apps", "Android needs your permission for this. If nothing opens, see Help › Fire TV.", "Allow") {
            runCatching { host.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${host.packageName}"))) }
                .onFailure { host.open(MainActivity.Section.HELP, "firetv") }
        }
        row("Proxy for internet video", "For networks that need one", prefs.proxy.ifEmpty { "None" }) {
            host.sheet.ask("Proxy", prefs.proxy, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "Address and port, such as 10.0.0.5:3128. Leave empty for none.") { v -> prefs.proxy = v; app.applyProxy(); host.refresh() }
        }
        row("Clear history", "The recent devices on the home screen", app.history.entries().size.toString()) { app.history.clear(); host.refresh() }
    }

    private fun LinearLayout.about() {
        val current = "You have version ${BuildConfig.VERSION_NAME}"
        when (val s = Updater.state) {
            is Updater.Available -> {
                row("Update to ${s.release.version}", current, "Install") { host.update(s.release) }
                val changes = s.release.changes
                if (changes.isNotEmpty()) addView(ui.card(ui.text("What's new", 14f, ui.muted, 500), ui.text(changes.take(1200), 15f)), Ui.wide())
            }
            is Updater.Downloading -> row("Downloading ${s.release.version}", "AirCast closes for a moment when it installs", "${s.percent}%") {}
            Updater.Installing -> row("Installing", "Confirm it in the window that Android opens", null) {}
            Updater.Checking -> row("Checking for updates", current, "…") {}
            Updater.UpToDate -> row("Check for updates", current, "Up to date") { Updater.check() }
            is Updater.Failed -> row("Check for updates", s.message, "Try again") { Updater.check() }
            Updater.Idle -> row("Check for updates", current, null) { Updater.check() }
        }
        toggle("Look for updates by itself", "Once a day, while AirCast is open, from its page on GitHub", prefs.updateCheck) { prefs.updateCheck = it }
        addView(ui.text("AirCast is free software under the GNU GPL v3, built on UxPlay, OpenSSL, libplist and Media3. Source code: github.com/Jackpison/AirCast", 14f, ui.muted)
            .apply { setPadding(ui.dp(4), ui.dp(12), 0, 0) })
    }
}
