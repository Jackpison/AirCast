package com.aircast.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aircast.app.App
import com.aircast.app.News
import com.aircast.app.BuildConfig
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.Updater
import com.aircast.app.media.Hub
import com.aircast.app.send.ScreenShareService
import com.aircast.core.Release

/** AirCast's main window: a menu at the side on TVs, a bar at the bottom on phones. */
class MainActivity : PromptActivity(), Hub.Listener {
    enum class Section(val title: String, val icon: Int) {
        SHARE("Share", R.drawable.ic_phone), HOME("Home", R.drawable.ic_home), FEATURES("Features", R.drawable.ic_apps),
        MEDIA("Media", R.drawable.ic_movie), RECORDINGS("Recordings", R.drawable.ic_record),
        SETTINGS("Settings", R.drawable.ic_settings), HELP("Help", R.drawable.ic_help)
    }

    private val prefs get() = App.instance.prefs
    private val sections = Section.entries.filter { it != if (App.isTv) Section.SHARE else Section.RECORDINGS }
    private var section = sections.first()

    /** The bar of a phone has room for four. The others open from Settings there. */
    private val inSettings = setOf(Section.FEATURES, Section.HELP)
    private fun parent(s: Section) = if (ui.compact && s in inSettings) Section.SETTINGS else sections.first()
    private lateinit var content: FrameLayout
    private lateinit var page: Page
    private val tabs = HashMap<Section, View>()
    private var status: LinearLayout? = null
    private var stale = false
    private var waitingUpdate: Release? = null
    private var intro: Intro? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        state?.getString("section")?.let { s -> section = sections.firstOrNull { it.name == s } ?: section }
        if (ui.compact) window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) // or the keyboard covers the buttons below a field
        build()
        if (!opened && state == null && prefs.intro && animates(this)) intro = Intro(ui) { intro?.let(root::removeView); intro = null }.also { root.addView(it, Ui.fill()); it.play() }
        opened = true
        if (state == null) handle(intent)
        if (prefs.receiving) ReceiverService.start(this)
        if (Build.VERSION.SDK_INT >= 33 && !App.isTv && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i; handle(i) }

    /** The quick settings button, or a link on a TV's page. */
    private fun handle(i: Intent) {
        if (Section.SHARE !in sections) return
        val link = i.dataString
        if (i.action != CONNECT && link == null) return
        open(Section.SHARE)
        (page as? SharePage)?.run { if (link != null) openLink(link) else connectLast() }
        intent = Intent(this, MainActivity::class.java) // once is enough, also when the phone turns
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("section", section.name) }

    override fun onStart() {
        super.onStart()
        Hub.listen(this)
        ReceiverService.onStateChanged = ::refresh
        App.instance.history.onChange = ::refresh
        ScreenShareService.onChanged = { if (section == Section.SHARE) refresh() }
        Updater.onChanged = { if (section == Section.HOME || section == Section.SETTINGS) refresh() else paintStatus() }
        refresh()
        (page as? SharePage)?.search()
        // Something may be waiting to be seen, because AirCast was not allowed to open by itself.
        if (Hub.mirrors.any { it.view == null }) App.instance.show(PlayerActivity::class.java)
    }

    override fun onResume() {
        super.onResume()
        Updater.checkDaily()
        Updater.ask()
        waitingUpdate?.let { if (Updater.mayInstall(this)) { waitingUpdate = null; Updater.install(this, it) } }
    }

    override fun onStop() {
        super.onStop()
        Hub.unlisten(this)
        ReceiverService.onStateChanged = null
        App.instance.history.onChange = null
        ScreenShareService.onChanged = null
        Updater.onChanged = null
        page.close()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && App.isTv && !prefs.background) ReceiverService.stop(this)
    }

    override fun onHubChanged() { if (!Hub.isIdle) LoopView.restNow(); if (section == Section.HOME) refresh() else paintStatus() }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); sheet.close(); build() }

    // --- Frame ---

    private fun build() {
        root.removeAllViews()
        root.setBackgroundColor(ui.ground)
        tabs.clear()
        content = FrameLayout(this)
        val compact = ui.compact
        val bar = LinearLayout(this).apply {
            orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.menu))
            gravity = Gravity.CENTER
            clipChildren = false; clipToPadding = false
            if (compact) setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4)) else setPadding(ui.dp(16), ui.dp(30), ui.dp(16), ui.dp(24))
        }
        status = null
        if (compact) sections.filter { it !in inSettings }.forEach { bar.addView(tab(it), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) }
        else {
            val mark = ImageView(this).apply { setImageResource(R.drawable.ic_mark); layoutParams = LinearLayout.LayoutParams(ui.dp(34), ui.dp(34)) }
            bar.addView(ui.row(mark, ui.wordmark(22f), gap = 12).apply { setPadding(ui.dp(12), 0, 0, ui.dp(20)) }, Ui.wide())
            sections.forEach {
                // What AirCast does comes first, what you do with AirCast itself after the line.
                if (it == Section.SETTINGS) bar.addView(View(this).apply { setBackgroundColor(getColor(R.color.edge)) }, LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { setMargins(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(12)) })
                bar.addView(entry(it), Ui.wide().apply { bottomMargin = ui.dp(4) })
            }
            bar.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
            status = ui.column(gap = 2).apply { setPadding(ui.dp(14), 0, 0, 0) }.also { bar.addView(it, Ui.wide()) }
        }
        val frame = LinearLayout(this).apply { orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        if (compact) { frame.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)); frame.addView(View(this).apply { setBackgroundColor(getColor(R.color.edge)) }, LinearLayout.LayoutParams(MATCH_PARENT, 1)); frame.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        else { frame.addView(bar, LinearLayout.LayoutParams(ui.dp(MENU), MATCH_PARENT)); frame.addView(View(this).apply { setBackgroundColor(getColor(R.color.edge)) }, LinearLayout.LayoutParams(1, MATCH_PARENT)); frame.addView(content, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
        root.addView(frame, Ui.fill())
        show(section)
        tabs[section]?.post { if (root.findFocus() == null) tabs[section]?.requestFocus() }
    }

    private fun tab(s: Section) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(0, ui.dp(8), 0, ui.dp(8))
        val title = if (s == Section.HOME && !App.isTv) "Receive" else s.title
        contentDescription = title
        addView(ImageView(context).apply { setImageResource(if (s == Section.HOME && !App.isTv) R.drawable.ic_receive else s.icon); isDuplicateParentStateEnabled = true; setPadding(0, ui.dp(4), 0, ui.dp(4)) }, LinearLayout.LayoutParams(ui.dp(60), ui.dp(32)))
        addView(ui.text(title, 12f, weight = 500).apply { gravity = Gravity.CENTER; isDuplicateParentStateEnabled = true; setPadding(0, ui.dp(4), 0, 0) },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        ui.clickable(this) { open(s) }
        tabs[s] = this
    }

    /** A line of the menu on a TV. */
    private fun entry(s: Section) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ui.dp(14), ui.dp(11), ui.dp(12), ui.dp(11))
        contentDescription = s.title
        addView(ImageView(context).apply { setImageResource(s.icon); isDuplicateParentStateEnabled = true }, LinearLayout.LayoutParams(ui.dp(23), ui.dp(23)).apply { marginEnd = ui.dp(14) })
        addView(ui.text(s.title, 17f, weight = 500, lines = 1).apply { isDuplicateParentStateEnabled = true }, Ui.share())
        ui.clickable(this) { open(s) }
        tabs[s] = this
    }

    /** What is going on, below the menu, whichever page is open. */
    private fun paintStatus() {
        val box = status ?: return
        box.removeAllViews()
        val update = (Updater.state as? Updater.Available)?.release
        val (line, detail) = when {
            Hub.mirrors.any { it.recorder != null } -> "Recording" to Hub.mirrors.first { it.recorder != null }.name
            !Hub.isIdle -> "Playing now" to Hub.mirrors.joinToString { it.name }.ifEmpty { "Media" }
            update != null -> "Update available" to "Version ${update.version}"
            section == Section.HOME && ReceiverService.running != null -> return // the banner says it already
            ReceiverService.webAddress != null -> "Ready" to prefs.name
            else -> "Not receiving" to ""
        }
        box.addView(ui.text(line, 14f, if (ReceiverService.webAddress != null) ui.good else ui.muted, 500, lines = 1))
        if (detail.isNotEmpty()) box.addView(ui.text(detail, 13f, ui.muted, lines = 1))
    }

    private fun paintTabs() = tabs.forEach { (s, v) ->
        val on = s == section || (ui.compact && section in inSettings && s == Section.SETTINGS)
        v.isSelected = on // also what screen readers say
        val rest = ui.box(if (on) ui.chosen else android.graphics.Color.TRANSPARENT, if (ui.compact) 16 else 14)
        // On a phone the open page is marked behind its picture alone, which leaves the bar calm.
        if (ui.compact) (v as LinearLayout).getChildAt(0).background = ui.states(rest, ui.box(ui.chosen, 16)) else v.background = ui.states(rest, ui.aimed())
        val colors = ui.swap(if (on) ui.accent else if (ui.compact) ui.muted else ui.cream, ui.accent)
        v as LinearLayout
        (v.getChildAt(0) as ImageView).imageTintList = colors
        (v.getChildAt(1) as TextView).setTextColor(colors)
    }

    private fun show(s: Section, topic: String? = null) {
        if (::page.isInitialized) page.close()
        section = s
        paintTabs()
        page = when (s) {
            Section.SHARE -> SharePage(this); Section.HOME -> HomePage(this); Section.FEATURES -> FeaturesPage(this)
            Section.MEDIA -> MediaPage(this, topic); Section.RECORDINGS -> MediaPage(this, MediaPage.RECORDINGS)
            Section.SETTINGS -> SettingsPage(this, topic); Section.HELP -> HelpPage(this, topic)
        }
        page.refresh()
        paintStatus()
        content.removeAllViews()
        content.addView(page.view, Ui.fill())
        page.body?.let(ui::arrive)
    }

    fun open(wanted: Section, topic: String? = null) {
        // Phones have no room for Recordings in the bar. There it is a list in Media.
        val s = if (wanted in sections) wanted else Section.MEDIA
        show(s, topic ?: MediaPage.RECORDINGS.takeIf { wanted == Section.RECORDINGS })
        (page as? SharePage)?.search()
        focusPage()
    }

    /** Puts the remote on the first item of the page. */
    fun focusPage() { if (App.isTv) content.post { page.firstFocus?.requestFocus() } }

    fun refresh() { paintStatus(); if (isCovered) stale = true else page.refresh() }
    override fun onUncovered() { if (stale) { stale = false; page.refresh() } }

    // --- Things Android has to answer ---

    /** Leads to the permission to open over other apps. Fire TV has no menu for it, so there the guide helps. */
    fun allowOpening() {
        val asked = !Build.MANUFACTURER.equals("Amazon", true) && runCatching {
            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")))
        }.isSuccess
        if (!asked) open(Section.HELP, "firetv")
    }

    /** A line that tells what the last update brought, or null when there is nothing to tell. */
    fun news(): View? = News.waiting().takeIf { it.isNotEmpty() }?.let { news ->
        ui.group().apply {
            addView(ui.line(R.drawable.ic_update, "New in AirCast ${BuildConfig.VERSION_NAME}", "See what changed with this update") {
                sheet.news("New in ${BuildConfig.VERSION_NAME}", news) { open(Section.SETTINGS, "Updates") }
                News.seen()
                refresh() // once the news are closed
            }, Ui.wide())
        }
    }

    fun update(release: Release) {
        if (Updater.mayInstall(this)) { Updater.install(this, release); return }
        sheet.confirm("Let AirCast install its updates",
            "Android asks this once. Switch on AirCast in the list that opens, then come back here." +
                if (App.isTv) " On Fire TV it is under Settings › My Fire TV › Developer options › Install unknown apps." else "", "Open settings") {
            waitingUpdate = release
            runCatching { startActivity(Updater.permissionIntent(this)) }.onFailure { App.instance.say("Please open the settings of this device yourself.") }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) { (page as? SharePage)?.onResult(request, result, data) }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        when (request) { SharePage.SOUND -> (page as? SharePage)?.askCapture(); MediaPage.FILES -> refresh() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        intro?.let { if (e.action == KeyEvent.ACTION_UP) it.skip(); return true }
        if (e.keyCode == KeyEvent.KEYCODE_BACK && !isCovered && (section != sections.first() || page.canGoBack)) {
            if (e.action == KeyEvent.ACTION_UP && !page.back()) { show(if (section == sections.first()) section else parent(section)); tabs[section]?.requestFocus() }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    companion object {
        const val CONNECT = "com.aircast.app.CONNECT"
        private const val MENU = 208
        /** Coming back to an app that still runs should be instant. */
        private var opened = false
    }
}
