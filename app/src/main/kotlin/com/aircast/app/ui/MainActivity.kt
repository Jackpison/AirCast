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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.aircast.app.App
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.Updater
import com.aircast.app.media.Hub
import com.aircast.app.send.ScreenShareService
import com.aircast.core.Release

/** AirCast's main window: a rail of sections on TVs, a bottom bar on phones. */
class MainActivity : PromptActivity(), Hub.Listener {
    enum class Section(val title: String, val icon: Int) {
        SHARE("Share", R.drawable.ic_phone), HOME("Home", R.drawable.ic_tv), MEDIA("Media", R.drawable.ic_folder),
        SETTINGS("Settings", R.drawable.ic_settings), HELP("Help", R.drawable.ic_help)
    }

    private val prefs get() = App.instance.prefs
    private val sections = Section.entries.filter { it != Section.SHARE || !App.isTv }
    private var section = sections.first()
    private lateinit var content: FrameLayout
    private lateinit var page: Page
    private val tabs = HashMap<Section, View>()
    private var stale = false
    private var waitingUpdate: Release? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        state?.getString("section")?.let { s -> section = sections.firstOrNull { it.name == s } ?: section }
        build()
        if (prefs.receiving) ReceiverService.start(this)
        if (Build.VERSION.SDK_INT >= 33 && !App.isTv && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("section", section.name) }

    override fun onStart() {
        super.onStart()
        Hub.listen(this)
        ReceiverService.onStateChanged = ::refresh
        App.instance.history.onChange = ::refresh
        ScreenShareService.onChanged = { if (section == Section.SHARE) refresh() }
        Updater.onChanged = { if (section == Section.HOME || section == Section.SETTINGS) refresh() }
        refresh()
        (page as? SharePage)?.search()
    }

    override fun onResume() {
        super.onResume()
        Updater.checkDaily()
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

    override fun onHubChanged() { if (section == Section.HOME) refresh() }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); sheet.close(); build() }

    // --- Frame ---

    private fun build() {
        root.removeAllViews()
        tabs.clear()
        content = FrameLayout(this)
        val compact = ui.compact
        val bar = LinearLayout(this).apply {
            orientation = if (compact) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(ui.raised)
            gravity = Gravity.CENTER
            clipChildren = false; clipToPadding = false
            if (!compact) setPadding(ui.dp(14), ui.dp(30), ui.dp(14), ui.dp(27))
        }
        if (!compact) {
            bar.addView(ImageView(this).apply { setImageResource(R.drawable.ic_mark) }, LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)))
            bar.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        }
        for (s in sections) bar.addView(tab(s), if (compact) LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            else LinearLayout.LayoutParams(ui.dp(76), WRAP_CONTENT).apply { bottomMargin = ui.dp(6) })
        if (!compact) bar.addView(View(this), LinearLayout.LayoutParams(1, 0, 1.4f))
        val frame = LinearLayout(this).apply { orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        if (compact) { frame.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)); frame.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        else { frame.addView(bar, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT)); frame.addView(content, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
        root.addView(frame, Ui.fill())
        show(section)
        tabs[section]?.post { if (root.findFocus() == null) tabs[section]?.requestFocus() }
    }

    private fun tab(s: Section) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(0, ui.dp(10), 0, ui.dp(if (ui.compact) 12 else 10))
        val title = if (s == Section.HOME && !App.isTv) "Receive" else s.title
        contentDescription = title
        addView(ImageView(context).apply { setImageResource(s.icon); isDuplicateParentStateEnabled = true }, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
        addView(ui.text(title, 12f, weight = 500).apply { gravity = Gravity.CENTER; isDuplicateParentStateEnabled = true; setPadding(0, ui.dp(4), 0, 0) },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        ui.clickable(this) { open(s) }
        tabs[s] = this
    }

    private fun paintTabs() = tabs.forEach { (s, v) ->
        val on = s == section
        v.background = ui.states(ui.box(if (on && !ui.compact) ui.raisedHigh else ui.raised, 18), ui.box(ui.cream, 18))
        val colors = ui.swap(if (on) ui.accent else ui.muted, ui.onAccent)
        v as LinearLayout
        (v.getChildAt(0) as ImageView).imageTintList = colors
        (v.getChildAt(1) as TextView).setTextColor(colors)
    }

    private fun show(s: Section, topic: String? = null) {
        if (::page.isInitialized) page.close()
        section = s
        paintTabs()
        page = when (s) {
            Section.SHARE -> SharePage(this); Section.HOME -> HomePage(this); Section.MEDIA -> MediaPage(this)
            Section.SETTINGS -> SettingsPage(this); Section.HELP -> HelpPage(this, topic)
        }
        page.refresh()
        content.removeAllViews()
        content.addView(page.view, Ui.fill())
        content.alpha = 0f
        content.animate().alpha(1f).setDuration(120).start()
    }

    fun open(s: Section, topic: String? = null) {
        show(s, topic)
        (page as? SharePage)?.search()
        focusPage()
    }

    /** Puts the remote on the first item of the page. */
    fun focusPage() { if (App.isTv) content.post { content.focusables().firstOrNull()?.requestFocus() } }

    fun refresh() { if (isCovered) stale = true else page.refresh() }
    override fun onUncovered() { if (stale) { stale = false; page.refresh() } }

    // --- Things Android has to answer ---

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
    override fun onActivityResult(request: Int, result: Int, data: Intent?) { (page as? SharePage)?.onCapture(result, data) }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        when (request) { SharePage.SOUND -> (page as? SharePage)?.askCapture(); MediaPage.FILES -> refresh() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK && !isCovered && (section != sections.first() || page.canGoBack)) {
            if (e.action == KeyEvent.ACTION_UP && !page.back()) { show(sections.first()); tabs[section]?.requestFocus() }
            return true
        }
        return super.dispatchKeyEvent(e)
    }
}
