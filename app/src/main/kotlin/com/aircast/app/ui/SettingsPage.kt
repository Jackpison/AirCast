package com.aircast.app.ui

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aircast.app.App
import com.aircast.app.BuildConfig
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.Updater

/** All settings: groups beside their contents on a TV, one after the other on a phone. */
class SettingsPage(host: MainActivity, topic: String? = null) : Page(host) {
    private val choices = Choices(host)
    private inner class Group(val name: String, val icon: Int, val about: () -> String, val below: LinearLayout.() -> Unit = {}, val fill: LinearLayout.() -> Unit) {
        val id = View.generateViewId()
        fun show(page: LinearLayout) { page.addView(ui.group().apply { fill() }, Ui.wide()); page.below() }
    }

    private val groups = listOf(
        Group("This device", R.drawable.ic_tv, { prefs.name }) { device() },
        Group("Ways to connect", R.drawable.ic_wifi, { "AirPlay, AirCast app, browsers and DLNA" }) { connections() },
        Group("Who can connect", R.drawable.ic_lock, { choices.access.value }) { access() },
        Group("Picture", R.drawable.ic_image, { "Resolution, delay and number of screens" }) { picture() },
        Group("Recording", R.drawable.ic_record, { choices.recording.value }) { recording() },
        Group("Running", R.drawable.ic_power, { "Background, opening animation and history" }) { running() },
        Group("Updates and about", R.drawable.ic_update, { (Updater.state as? Updater.Available)?.let { "Version ${it.release.version} is ready" } ?: "Version ${BuildConfig.VERSION_NAME}" }, { notes() }) { about() },
    )
    private var group = groups.firstOrNull { it.name == topic } ?: groups.first()
    /** On a phone: whether [group] is open, or the list of all groups. */
    private var inside = ui.compact && groups.any { it.name == topic }
    override val canGoBack get() = inside
    override fun back() = inside.also { if (it) enter(null) }
    private fun enter(g: Group?) { inside = g != null; if (g != null) group = g; fill(fresh = true) }

    private val pane = Pane(host)
    override val view: View = if (ui.compact) pane else LinearLayout(host).apply {
        val menu = ui.column(heading("Settings").apply { minimumHeight = ui.dp(HEAD) })
        groups.forEach { g -> menu.addView(ui.line(g.icon, g.name, more = false, onFocus = { select(g) }) { select(g); pane.focusables().firstOrNull()?.requestFocus() }.apply { id = g.id }, Ui.wide()) }
        menu.setPadding(ui.dp(40), ui.dp(28), ui.dp(4), ui.dp(24))
        clipChildren = false
        addView(Pane(host).apply { show(menu) }, LinearLayout.LayoutParams(ui.dp(284), MATCH_PARENT))
        addView(pane, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
    }

    // The remote starts on the open group, since moving over the others opens them.
    override val firstFocus: View? get() = view.findViewById<View>(group.id) ?: super.firstFocus

    override val body get() = pane.body

    init { mark() }

    private fun select(g: Group) { if (g !== group) { group = g; mark(); fill(fresh = true) } }

    /** Keeps the open group visible while the remote is on its contents. */
    private fun mark() = groups.forEach { g ->
        val v = view.findViewById<LinearLayout>(g.id) ?: return@forEach
        val here = g === group
        v.background = ui.states(ui.box(if (here) ui.chosen else Color.TRANSPARENT, 13), ui.aimed(13))
        val colors = ui.swap(if (here) ui.accent else ui.soft, ui.accent)
        (v.getChildAt(0) as ImageView).imageTintList = colors
        ((v.getChildAt(1) as LinearLayout).getChildAt(0) as TextView).apply { isDuplicateParentStateEnabled = true; setTextColor(ui.swap(if (here) ui.accent else ui.cream, ui.accent)) }
        (v.getChildAt(1) as View).isDuplicateParentStateEnabled = true
    }

    override fun refresh() = fill(fresh = false)

    private fun fill(fresh: Boolean) {
        if (ui.compact) {
            val page = ui.column(heading(if (inside) group.name else "Settings"), gap = 10)
            if (inside) group.show(page) else {
                page.addView(ui.group().apply { groups.forEach { g -> addView(ui.line(g.icon, g.name, g.about()) { enter(g) }, Ui.wide()) } }, Ui.wide())
                page.addView(ui.section("More"))
                page.addView(ui.group().apply {
                    addView(ui.line(R.drawable.ic_apps, "Features", "Everything AirCast can do") { host.open(MainActivity.Section.FEATURES) }, Ui.wide())
                    addView(ui.line(R.drawable.ic_help, "Help", "How to share from each device") { host.open(MainActivity.Section.HELP) }, Ui.wide())
                }, Ui.wide())
            }
            pane.show(page.pad(), fresh)
            return
        }
        val page = ui.column(gap = 10)
        group.show(page)
        page.setPadding(ui.dp(18), ui.dp(28 + HEAD), ui.dp(40), ui.dp(30)) // level with the first group beside it
        // Going left leads back to the group these belong to, not to whichever is nearest.
        page.getTouchables().forEach { it.nextFocusLeftId = group.id }
        pane.show(page, fresh)
    }

    // --- Rows ---

    private fun LinearLayout.toggle(name: String, detail: String, on: Boolean, set: (Boolean) -> Unit) =
        addView(ui.line(null, name, detail, on = on) { set(!on); host.refresh() }, Ui.wide())

    private fun LinearLayout.row(name: String, detail: String?, value: String?, click: () -> Unit) = addView(ui.line(null, name, detail, value, onClick = click), Ui.wide())

    private fun LinearLayout.pick(c: Choice<*>) = row(c.name, c.detail, c.value) { c.ask(host) }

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
        pick(choices.access)
        row("Remembered devices", "These connect without asking", app.access.devices().size.toString()) { forgetDevices(host) }
    }

    private fun LinearLayout.picture() {
        pick(choices.resolution)
        toggle("HEVC", "Needed for anything above 1080p from Apple devices", prefs.hevc) { apply { prefs.hevc = it } }
        pick(choices.delay)
        toggle("Fill the screen", "Crops the picture instead of showing black bars", prefs.fill) { prefs.fill = it }
        toggle("Hardware decoding", "Keep this on unless the picture is damaged", prefs.hardware) { apply { prefs.hardware = it } }
        pick(choices.screens)
        toggle("Show connection speed", "For a few seconds when a screen appears", prefs.showSpeed) { prefs.showSpeed = it }
    }

    private fun LinearLayout.recording() {
        pick(choices.recording)
        row("Recordings", "Play, copy or delete them under Media", null) { host.open(MainActivity.Section.RECORDINGS) }
    }

    private fun LinearLayout.running() {
        toggle("Stay ready in the background", "Receive while other apps are open", prefs.background) { prefs.background = it }
        if (BuildConfig.FLAVOR == "tv") toggle("Start with the device", "Ready as soon as the TV is on", prefs.startOnBoot) { prefs.startOnBoot = it }
        toggle("Keep music playing", "When you leave the player", prefs.keepPlaying) { prefs.keepPlaying = it }
        if (BuildConfig.FLAVOR == "tv" && Build.VERSION.SDK_INT >= 29 && !Settings.canDrawOverlays(host)) row("Open by itself over other apps", "Android needs your permission for this. If nothing opens, see Help › Fire TV.", "Allow") {
            runCatching { host.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${host.packageName}"))) }
                .onFailure { host.open(MainActivity.Section.HELP, "firetv") }
        }
        toggle("Opening animation", "Shows the logo for a second when AirCast starts", prefs.intro) { prefs.intro = it }
        row("Proxy for internet video", "For networks that need one", prefs.proxy.ifEmpty { "None" }) {
            host.sheet.ask("Proxy", prefs.proxy, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "Address and port, such as 10.0.0.5:3128. Leave empty for none.") { v -> prefs.proxy = v; app.applyProxy(); host.refresh() }
        }
        row("Clear history", "The recent devices on the home screen", app.history.entries().size.toString()) { app.history.clear(); host.refresh() }
    }

    private fun LinearLayout.about() {
        val current = "You have version ${BuildConfig.VERSION_NAME}"
        when (val s = Updater.state) {
            is Updater.Available -> row("Update to ${s.release.version}", current, "Install") { host.update(s.release) }
            is Updater.Downloading -> row("Downloading ${s.release.version}", "AirCast closes for a moment when it installs", "${s.percent}%") {}
            Updater.Installing -> row("Installing", "Confirm it in the window that Android opens", null) {}
            Updater.Checking -> row("Checking for updates", current, "…") {}
            Updater.UpToDate -> row("Check for updates", current, "Up to date") { Updater.check() }
            is Updater.Failed -> row("Check for updates", s.message, "Try again") { Updater.check() }
            Updater.Idle -> row("Check for updates", current, null) { Updater.check() }
        }
        toggle("Look for updates by itself", "Once a day, while AirCast is open, from its page on GitHub", prefs.updateCheck) { prefs.updateCheck = it }
    }

    /** Below the last group. */
    private fun LinearLayout.notes() {
        (Updater.state as? Updater.Available)?.release?.changes?.takeIf { it.isNotEmpty() }?.let {
            addView(ui.section("What's new"))
            addView(ui.card(ui.text(it.take(1200), 15f, ui.soft)), Ui.wide())
        }
        addView(ui.text("AirCast is free software under the GNU GPL v3, built on UxPlay, OpenSSL, libplist and Media3. Source code: github.com/Jackpison/AirCast", 14f, ui.muted).apply { setPadding(ui.dp(4), ui.dp(6), 0, 0) })
    }

    private companion object { const val HEAD = 60 }
}
