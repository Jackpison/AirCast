package com.aircast.app.ui

import android.graphics.Color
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
import com.aircast.app.media.Recordings
import com.aircast.core.AccessMode

/** All settings: groups beside their contents on a TV, one after the other on a phone. */
class SettingsPage(host: MainActivity, topic: String? = null) : Page(host) {
    private val choices = Choices(host)
    private val tv = BuildConfig.FLAVOR == "tv"
    /** [lead] says what a group is for, [about] what is set in it now. */
    private inner class Group(val name: String, val icon: Int, val lead: String, val about: () -> String, val fill: LinearLayout.() -> Unit) { val id = View.generateViewId() }

    private val groups = listOf(
        Group("General", if (tv) R.drawable.ic_tv else R.drawable.ic_phone, "The name of this ${if (tv) "TV" else "phone"}, and how AirCast starts", { prefs.name }) { general() },
        Group("Connections", R.drawable.ic_wifi, "What can share to this ${if (tv) "TV" else "phone"}", ::ways) { connections() },
        Group("Security", R.drawable.ic_lock, "Who may connect, and what AirCast remembers", { when (prefs.accessMode) { AccessMode.ASK -> "Asks first"; AccessMode.PIN -> "Needs a PIN"; AccessMode.OPEN -> "Allows everyone" } }) { security() },
        Group("Picture & sound", R.drawable.ic_image, "How a shared screen looks and plays", { choices.resolution.value.let { if (it == "Automatic") "Automatic quality" else "Up to $it" } }) { picture() },
        Group("Recording", R.drawable.ic_record, "Save what is on the screen as a video", { choices.recording.value }) { recording() },
        Group("Updates", R.drawable.ic_update, UpdatesPage.LEAD, { UpdatesPage.about().first }) { UpdatesPage(host).fill(this) },
    ).filter { it.name != "Updates" || !App.isTv } // the menu of a TV has it
    private var group = groups.firstOrNull { it.name == topic } ?: groups.first()
    /** On a phone: whether [group] is open, or the list of all groups. */
    private var inside = ui.compact && groups.any { it.name == topic }
    override val canGoBack get() = inside
    override fun back() = inside.also { if (it) enter(null) }
    private fun enter(g: Group?) { inside = g != null; if (g != null) group = g; fill(fresh = true) }

    private val pane = Pane(host)
    override val view: View = if (ui.compact) pane else LinearLayout(host).apply {
        val menu = ui.column(heading("Settings").apply { minimumHeight = ui.dp(HEAD) })
        groups.forEach { g -> menu.addView(ui.line(g.icon, g.name, g.about(), more = false, onFocus = { select(g) }) { select(g); pane.focusables().firstOrNull()?.requestFocus() }.apply { id = g.id }, Ui.wide()) }
        menu.setPadding(ui.dp(SideMenu.GAP), ui.dp(28), ui.dp(4), ui.dp(24))
        clipChildren = false
        addView(Pane(host).apply { show(menu) }, LinearLayout.LayoutParams(ui.dp(276), MATCH_PARENT))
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
        ((v.getChildAt(1) as LinearLayout).getChildAt(1) as TextView).text = g.about()
    }

    override fun refresh() { mark(); fill(fresh = false) }

    private fun fill(fresh: Boolean) {
        if (ui.compact) {
            val page = if (inside) ui.column(heading(group.name, group.lead), gap = 10) else ui.column(heading("Settings"), gap = 10)
            if (inside) group.fill(page) else {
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
        val title = ui.column(ui.text(group.name, 21f, weight = 700), ui.text(group.lead, 15f, ui.muted), gap = 2).apply { minimumHeight = ui.dp(HEAD) }
        val page = ui.column(title, gap = 10)
        group.fill(page)
        page.setPadding(ui.dp(18), ui.dp(28), ui.dp(40), ui.dp(30)) // level with the first group beside it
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

    private fun LinearLayout.card(name: String? = null, rows: LinearLayout.() -> Unit) {
        if (name != null) addView(ui.section(name))
        addView(ui.group().apply(rows), Ui.wide())
    }

    private fun ways() = listOfNotNull("AirPlay".takeIf { prefs.airPlay }, "Android".takeIf { prefs.webCast }, "DLNA".takeIf { prefs.dlna }).ifEmpty { listOf("All off") }.joinToString(", ")

    private fun LinearLayout.general() {
        card {
            row(if (tv) "TV name" else "Phone name", "Shown on your devices", prefs.name) {
                host.sheet.ask(if (tv) "TV name" else "Phone name", prefs.name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, "For example Living room.", maxLength = 40) { v -> apply { prefs.name = v }; host.refresh() }
            }
        }
        card("Starting") {
            if (tv) toggle("Start with the TV", "Ready as soon as the TV is on", prefs.startOnBoot) { prefs.startOnBoot = it }
            toggle("Run in the background", "Receive while you use other apps", prefs.background) { prefs.background = it }
            if (tv && !app.canOpenByItself) row("Open by itself over other apps", "Without this, AirCast must be open to receive something", "Allow") { host.allowOpening() }
            toggle("Opening animation", "Show the logo when AirCast opens", prefs.intro) { prefs.intro = it }
        }
    }

    private fun LinearLayout.connections() {
        card {
            toggle("AirPlay", "iPhone, iPad and Mac", prefs.airPlay) { apply { prefs.airPlay = it } }
            toggle("Android and browsers", "The AirCast app, Chrome, Edge and other AirCast TVs", prefs.webCast) { apply { prefs.webCast = it } }
            toggle("DLNA", "Media apps that send videos, music and photos", prefs.dlna) { apply { prefs.dlna = it } }
        }
        card("Advanced") {
            toggle("Add the type to the name", "“${prefs.name} (AirPlay)”", prefs.showProtocol) { apply { prefs.showProtocol = it } }
            row("Proxy", "Only for networks that need one for internet video", prefs.proxy.ifEmpty { "None" }) {
                host.sheet.ask("Proxy", prefs.proxy, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "Address and port, such as 10.0.0.5:3128. Leave empty for none.") { v -> prefs.proxy = v; app.applyProxy(); host.refresh() }
            }
        }
    }

    private fun LinearLayout.security() {
        card {
            pick(choices.access)
            row("Allowed devices", "They connect without asking", app.access.devices().size.toString()) { forgetDevices(host) }
        }
        card("Privacy") {
            row("Clear recent devices", "The list on the home screen", app.history.entries().size.toString()) { app.history.clear(); host.refresh() }
        }
    }

    private fun LinearLayout.picture() {
        card {
            pick(choices.resolution)
            pick(choices.fps)
            toggle("Fill the screen", "Crop the picture instead of showing black bars", prefs.fill) { prefs.fill = it }
            pick(choices.delay)
            pick(choices.screens)
            toggle("Keep music playing", "After you leave the player", prefs.keepPlaying) { prefs.keepPlaying = it }
        }
        card("Advanced") {
            toggle("HEVC video", "Needed above 1080p from Apple devices", prefs.hevc) { apply { prefs.hevc = it } }
            toggle("Hardware decoding", "Switch off only if the picture is damaged", prefs.hardware) { apply { prefs.hardware = it } }
            toggle("Show connection speed", "For a few seconds when a screen appears", prefs.showSpeed) { prefs.showSpeed = it }
        }
    }

    private fun LinearLayout.recording() = card {
        pick(choices.recording)
        row("Saved recordings", "Play, copy or delete them", Recordings.list().size.toString()) { host.open(MainActivity.Section.RECORDINGS) }
    }

    private companion object { const val HEAD = 60 }
}
