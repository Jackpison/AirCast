package com.aircast.app.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.aircast.app.App
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.ShareCode
import com.aircast.app.media.Hub
import com.aircast.app.media.VideoDecoder
import com.aircast.app.send.ScreenShareService
import com.aircast.app.send.Tv
import com.aircast.core.AccessMode

/** AirCast's main window: a rail of sections on TVs, a bottom bar on phones. */
class MainActivity : PromptActivity(), Hub.Listener {
    private enum class Section(val title: String, val icon: Int) {
        SHARE("Share", R.drawable.ic_phone), HOME("Home", R.drawable.ic_tv), MEDIA("Media", R.drawable.ic_folder),
        SETTINGS("Settings", R.drawable.ic_settings), HELP("Help", R.drawable.ic_help)
    }

    private val app get() = App.instance
    private val prefs get() = app.prefs
    private val sections = Section.entries.filter { it != Section.SHARE || !App.isTv }
    private var section = sections.first()
    private lateinit var content: FrameLayout
    private val tabs = HashMap<Section, View>()
    private var browser: MediaBrowser? = null
    private var helpFor: String? = null
    private var tvs = ArrayList<Tv>()
    private var searching = false
    private var chosen: Tv? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        state?.getString("section")?.let { s -> section = sections.firstOrNull { it.name == s } ?: section }
        build()
        if (prefs.receiving) ReceiverService.start(this)
        if (Build.VERSION.SDK_INT >= 33 && !App.isTv && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putString("section", section.name) }

    override fun onStart() {
        super.onStart()
        Hub.listen(this)
        ReceiverService.onStateChanged = ::refresh
        app.history.onChange = ::refresh
        ScreenShareService.onChanged = { if (section == Section.SHARE) refresh() }
        refresh()
        if (section == Section.SHARE) search()
    }

    override fun onStop() {
        super.onStop()
        Hub.unlisten(this)
        ReceiverService.onStateChanged = null
        app.history.onChange = null
        ScreenShareService.onChanged = null
        ShareCode.close()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing && App.isTv && !prefs.background) ReceiverService.stop(this)
    }

    override fun onHubChanged() { if (section == Section.HOME) refresh() }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); build() }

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
            if (!compact) setPadding(ui.dp(14), ui.dp(27), ui.dp(14), ui.dp(27))
        }
        if (!compact) {
            bar.addView(ImageView(this).apply { setImageResource(R.drawable.ic_mark) }, LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)))
            bar.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        }
        for (s in sections) bar.addView(tab(s, compact), if (compact) LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) else LinearLayout.LayoutParams(ui.dp(76), WRAP_CONTENT).apply { bottomMargin = ui.dp(6) })
        if (!compact) bar.addView(View(this), LinearLayout.LayoutParams(1, 0, 1.4f))
        val frame = LinearLayout(this).apply { orientation = if (compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        if (compact) { frame.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)); frame.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        else { frame.addView(bar, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT)); frame.addView(content, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
        root.addView(frame, Ui.fill())
        refresh()
        tabs[section]?.post { if (root.findFocus() == null) tabs[section]?.requestFocus() }
    }

    private fun tab(s: Section, compact: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(0, ui.dp(10), 0, ui.dp(if (compact) 12 else 10))
        val title = if (s == Section.HOME && !App.isTv) "Receive" else s.title
        contentDescription = title
        addView(ImageView(context).apply { setImageResource(s.icon); isDuplicateParentStateEnabled = true }, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
        addView(ui.text(title, 12f, weight = 500).apply { gravity = Gravity.CENTER; isDuplicateParentStateEnabled = true; setPadding(0, ui.dp(4), 0, 0) })
        ui.clickable(this) { open(s) }
        tabs[s] = this
    }

    private fun paintTabs() = tabs.forEach { (s, v) ->
        val on = s == section
        v.background = ui.states(ui.box(if (on && !ui.compact) ui.raisedHigh else ui.raised, 16), ui.box(ui.accent, 16))
        val colors = ui.swap(if (on) ui.accent else ui.muted, ui.onAccent)
        v as LinearLayout
        (v.getChildAt(0) as ImageView).imageTintList = colors
        (v.getChildAt(1) as TextView).setTextColor(colors)
    }

    private fun open(s: Section) {
        if (s != section) { ShareCode.close(); helpFor = null; browser = null }
        section = s
        refresh()
        if (s == Section.SHARE) search()
        if (App.isTv) content.post { content.focusSearch(View.FOCUS_RIGHT); firstFocusable(content)?.requestFocus() }
    }

    private fun firstFocusable(v: View): View? = v.getFocusables(View.FOCUS_FORWARD).firstOrNull()

    /** Rebuilds the visible section, keeping the remote's place in it. */
    private fun refresh() {
        paintTabs()
        val old = content.getChildAt(0) as? ScrollView
        val scroll = old?.scrollY ?: 0
        val spots = old?.getFocusables(View.FOCUS_FORWARD).orEmpty()
        val place = spots.indexOf(root.findFocus())
        val sameSection = content.tag == section
        content.tag = section
        val body = when (section) {
            Section.SHARE -> share(); Section.HOME -> home(); Section.MEDIA -> media(); Section.SETTINGS -> settings(); Section.HELP -> help()
        }
        val pad = ui.dp(if (ui.compact) 20 else 40)
        body.setPadding(pad, ui.dp(if (ui.compact) 24 else 30), pad, ui.dp(30))
        body.clipToPadding = false; body.clipChildren = false
        val page = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; isFocusable = false; addView(body) }
        content.removeAllViews()
        content.addView(page, Ui.fill())
        if (sameSection) page.post {
            page.scrollTo(0, scroll)
            if (place >= 0) page.getFocusables(View.FOCUS_FORWARD).let { it.getOrNull(place.coerceAtMost(it.size - 1)) }?.requestFocus()
        }
    }

    private fun title(t: String) = ui.text(t, if (ui.compact) 28f else 32f, weight = 700)

    // --- Home: what to pick on the other device ---

    private fun home(): LinearLayout {
        val network = ReceiverService.findNetwork(this)
        val on = ReceiverService.running != null
        if (!on) return ui.column(title("Receive on this device"),
            ui.text("Let phones and computers on this network show their screen here.", 17f, ui.muted),
            ui.button("Start receiving", primary = true) { prefs.receiving = true; ReceiverService.start(this); App.later(600, ::refresh) }.fit(), gap = 14)

        val ready = network != null && ReceiverService.webAddress != null
        val busy = !Hub.isIdle
        val main = ui.column(gap = 0)
        main.addView(ui.row(View(this).apply { background = ui.box(if (ready) ui.good else ui.danger, 6); layoutParams = LinearLayout.LayoutParams(ui.dp(10), ui.dp(10)) },
            ui.text(when { busy -> "Playing now"; ready -> "Ready"; network == null -> "No network"; else -> "Starting…" }, 16f, ui.muted, 500), gap = 10))
        main.addView(ui.text(prefs.name, if (ui.compact) 42f else 62f, weight = 700, lines = 2).apply {
            letterSpacing = -0.02f; setPadding(0, ui.dp(4), 0, 0)
        })
        main.addView(ui.text(if (network == null) "Connect this device to Wi-Fi to start casting." else "Pick this name on the device you want to share.", 19f, ui.muted).apply { setPadding(0, ui.dp(2), 0, ui.dp(26)) })
        if (busy) main.addView(ui.button("Back to what's playing", primary = true) { app.show(PlayerActivity::class.java) }.fit(), Ui.wide().apply { bottomMargin = ui.dp(16) })
        ReceiverService.problems.takeIf { it.isNotEmpty() }?.let {
            main.addView(ui.text("Not running: ${it.joinToString(", ")}. Another casting app may be using the same port. Close it, then restart AirCast.", 16f, ui.danger), Ui.wide().apply { bottomMargin = ui.dp(16) })
        }
        fun way(icon: Int, who: String, how: String, topic: String) = ui.item(icon, who, how) { helpFor = topic; section = Section.HELP; refresh(); if (App.isTv) content.post { firstFocusable(content)?.requestFocus() } }
        main.addView(ui.column(
            way(R.drawable.ic_phone, "iPhone, iPad, Mac", if (prefs.airPlay) "Control Centre › Screen Mirroring" else "AirPlay is switched off in Settings", "iphone"),
            way(R.drawable.ic_phone, "Android", if (prefs.webCast) "Open AirCast on the phone › Share" else "Phone sharing is switched off in Settings", "android"),
            way(R.drawable.ic_tv, "Windows, Chromebook, Mac", if (prefs.webCast) "In a browser, open ${ReceiverService.webAddress ?: "…"}" else "Browser sharing is switched off in Settings", "windows"),
            gap = 10))

        val side = ui.column(gap = 14)
        side.addView(ui.card(ui.text("Network", 14f, ui.muted, 500),
            ui.text(network?.let { it.kind + if (it.detail.isNotEmpty()) " · ${it.detail}" else "" } ?: "Not connected", 18f, weight = 500),
            ui.text(network?.address?.hostAddress ?: "", 15f, ui.muted),
            ui.text(advice(network?.detail ?: ""), 14f, ui.muted)), Ui.wide())
        side.addView(ui.card(ui.text("Picture", 14f, ui.muted, 500), ui.text(capability, 18f, weight = 500),
            ui.text(if (prefs.hardware) "Decoded by the video chip" else "Hardware decoding is off", 14f, ui.muted)), Ui.wide())
        val recent = app.history.entries().take(3)
        if (recent.isNotEmpty()) side.addView(ui.card(ui.text("Recent", 14f, ui.muted, 500), gap = 8).apply {
            recent.forEach { addView(ui.column(ui.text(it.name, 16f, weight = 500, lines = 1), ui.text("${it.what} · ${ago(it.at)}", 13f, ui.muted, lines = 1))) }
        }, Ui.wide())

        return LinearLayout(this).apply {
            if (ui.compact) {
                orientation = LinearLayout.VERTICAL
                addView(main, Ui.wide()); addView(side, Ui.wide().apply { topMargin = ui.dp(20) })
                addView(ui.button("Stop receiving") { prefs.receiving = false; ReceiverService.stop(this@MainActivity); App.later(300, ::refresh) }, Ui.wide().apply { topMargin = ui.dp(20) })
            } else {
                gravity = Gravity.CENTER_VERTICAL
                addView(main, Ui.share(1.75f).apply { marginEnd = ui.dp(36) }); addView(side, Ui.share())
            }
        }
    }

    private fun View.fit() = apply { layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT) }

    private fun advice(detail: String): String {
        val speed = Regex("(\\d+) Mbps").find(detail)?.groupValues?.get(1)?.toIntOrNull()
        return when {
            detail.startsWith("2.4") -> "Use 5 GHz Wi-Fi for smoother video"
            speed != null && speed < 60 -> "Weak signal. Move closer to the router"
            detail.isEmpty() -> ""
            else -> "Fast enough for smooth video"
        }
    }

    private val capability by lazy {
        val h265 = VideoDecoder.hardwareLimit("h265", 60.0)
        val h264 = VideoDecoder.hardwareLimit("h264", 60.0)
        when { maxOf(h264, h265) >= 2160 -> "Up to 4K at 60 fps"; maxOf(h264, h265) > 0 -> "Up to ${maxOf(h264, h265)}p at 60 fps"; else -> "No video chip found" }
    }

    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60_000
        return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 1440 -> "${m / 60} h ago"; else -> "${m / 1440} d ago" }
    }

    // --- Share this phone ---

    private fun share(): LinearLayout {
        val s = ScreenShareService
        val page = ui.column(gap = 14)
        page.addView(title("Share this phone"))
        when (s.phase) {
            ScreenShareService.Phase.IDLE -> {
                s.message?.let { page.addView(ui.text(it, 16f, ui.danger)) }
                page.addView(ui.text(if (searching) "Looking for TVs running AirCast…" else if (tvs.isEmpty()) "No TV found. Open AirCast on the TV and connect both to the same Wi-Fi." else "Choose a TV", 17f, ui.muted))
                tvs.forEach { tv -> page.addView(ui.item(R.drawable.ic_tv, tv.name, tv.host) { connect(tv) }, Ui.wide()) }
                page.addView(ui.row(ui.button("Search again") { search() }, ui.button("Enter address") { typeAddress() }, gap = 12))
                if (Build.VERSION.SDK_INT >= 29) page.addView(toggle("Share sound", "Some apps, such as music and film services, do not allow their sound to be shared.", prefs.shareSound) { prefs.shareSound = it }, Ui.wide())
                page.addView(ui.item(null, "Picture quality", null, "${prefs.shareQuality}p") { choose("Picture quality", listOf(720, 1080, 1440), prefs.shareQuality, { "${it}p" }) { prefs.shareQuality = it } }, Ui.wide())
            }
            ScreenShareService.Phase.PIN -> {
                page.addView(ui.text("Enter the PIN shown on ${s.tvName}", 18f))
                s.message?.let { page.addView(ui.text(it, 15f, ui.danger)) }
                val field = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; textSize = 34f; hint = "0000"; filters = arrayOf(android.text.InputFilter.LengthFilter(4)) }
                page.addView(field, Ui.wide())
                page.addView(ui.row(ui.button("Connect", primary = true) { s.enterPin(field.text.toString()) }, ui.button("Cancel") { s.stop(this) }, gap = 12))
                field.post { field.requestFocus() }
            }
            else -> {
                page.addView(ui.text(when (s.phase) { ScreenShareService.Phase.CONNECTING -> "Connecting to ${s.tvName}…"; ScreenShareService.Phase.WAITING -> "Say yes on ${s.tvName}: choose Allow with the TV remote."; else -> "Your screen is on ${s.tvName}." }, 20f, weight = 500))
                page.addView(ui.button(if (s.phase == ScreenShareService.Phase.SHARING) "Stop sharing" else "Cancel", primary = true) { s.stop(this) }.fit())
            }
        }
        return page
    }

    private fun search() {
        if (searching || ScreenShareService.phase != ScreenShareService.Phase.IDLE) return
        searching = true
        tvs = ArrayList()
        refresh()
        App.background {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            val lock = wifi.createMulticastLock("aircast-search").apply { acquire() }
            try { Tv.search(ReceiverService.findNetwork(this)?.address) { tv -> App.ui { tvs += tv; if (section == Section.SHARE) refresh() } } }
            finally { lock.release(); App.ui { searching = false; if (section == Section.SHARE) refresh() } }
        }
    }

    private fun typeAddress() = ask("TV address, shown on its home screen", prefs.lastTv.ifEmpty { "192.168." }, InputType.TYPE_CLASS_PHONE) {
        val tv = Tv.typed(it)
        if (tv == null) toast("That is not an address like 192.168.1.20") else connect(tv)
    }

    private fun connect(tv: Tv) {
        chosen = tv
        if (Build.VERSION.SDK_INT >= 29 && prefs.shareSound && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 2)
        } else askCapture()
    }

    private fun askCapture() {
        val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION") startActivityForResult(m.createScreenCaptureIntent(), 1)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        val tv = chosen ?: return
        if (request == 1 && result == Activity.RESULT_OK && data != null) ScreenShareService.start(this, data, tv)
    }

    override fun onRequestPermissionsResult(request: Int, permissions: Array<out String>, results: IntArray) {
        if (request == 2) askCapture() // without the permission the picture is shared silently
        if (request == 3) { refresh() }
    }

    // --- Media ---

    private fun media(): LinearLayout {
        val b = browser ?: MediaBrowser(this, ui, { r -> requestPermissions(r, 3) }) { refresh() }.also { browser = it }
        return b.build(title(b.title))
    }

    // --- Settings ---

    private fun toggle(name: String, detail: String, on: Boolean, set: (Boolean) -> Unit) =
        ui.item(null, name, detail, if (on) "On" else "Off") { set(!on); refresh() }

    private fun <T> choose(name: String, options: List<T>, current: T, label: (T) -> String, set: (T) -> Unit) {
        AlertDialog.Builder(this).setTitle(name).setSingleChoiceItems(options.map(label).toTypedArray(), options.indexOf(current)) { d, i ->
            set(options[i]); d.dismiss(); refresh()
        }.show()
    }

    private fun ask(title: String, value: String, type: Int, done: (String) -> Unit) {
        val field = EditText(this).apply { setText(value); setSelection(text.length); inputType = type; setSingleLine() }
        val box = FrameLayout(this).apply { setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0); addView(field) }
        AlertDialog.Builder(this).setTitle(title).setView(box).setPositiveButton("Save") { _, _ -> done(field.text.toString()) }.setNegativeButton("Cancel", null).show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    /** Settings that other devices notice need the receivers to start again. */
    private fun apply(change: () -> Unit) { change(); ReceiverService.restart(this) }

    private fun settings(): LinearLayout {
        val page = ui.column(gap = 10)
        fun group(name: String) = page.addView(ui.text(name, 15f, ui.accent, 500).apply { setPadding(ui.dp(4), ui.dp(16), 0, 0) })
        fun add(v: View) = page.addView(v, Ui.wide())
        page.addView(title("Settings"))

        group("This device")
        add(ui.item(null, "Name", "What others see when they look for this device", prefs.name) {
            ask("Name", prefs.name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS) { v -> apply { prefs.name = v }; refresh() }
        })
        add(toggle("Show the protocol in the name", "For example “${prefs.name} (AirPlay)”", prefs.showProtocol) { apply { prefs.showProtocol = it } })

        group("Ways to connect")
        add(toggle("AirPlay", "iPhone, iPad and Mac", prefs.airPlay) { apply { prefs.airPlay = it } })
        add(toggle("AirCast app and browsers", "Android, Windows, ChromeOS and other AirCast TVs", prefs.webCast) { apply { prefs.webCast = it } })
        add(toggle("DLNA", "Videos, music and photos from media apps", prefs.dlna) { apply { prefs.dlna = it } })

        group("Who can connect")
        add(ui.item(null, "New devices", when (prefs.accessMode) {
            AccessMode.OPEN -> "Anyone on this network can cast without asking"
            AccessMode.ASK -> "You approve each device once with the remote"
            AccessMode.PIN -> "Each device enters a PIN from the TV once"
        }, when (prefs.accessMode) { AccessMode.OPEN -> "Allow all"; AccessMode.ASK -> "Ask me"; AccessMode.PIN -> "PIN" }) {
            choose("New devices", AccessMode.entries.toList(), prefs.accessMode, { when (it) { AccessMode.OPEN -> "Allow all"; AccessMode.ASK -> "Ask me on the TV"; AccessMode.PIN -> "Use a PIN" } }) { apply { prefs.accessMode = it } }
        })
        val known = app.access.devices()
        add(ui.item(null, "Remembered devices", "These connect without asking", known.size.toString()) {
            if (known.isEmpty()) toast("No devices yet") else AlertDialog.Builder(this).setTitle("Choose a device to forget")
                .setItems(known.map { it.name }.toTypedArray()) { _, i -> app.access.forget(known[i].id); refresh() }
                .setPositiveButton("Forget all") { _, _ -> app.access.forgetAll(); refresh() }.setNegativeButton("Cancel", null).show()
        })

        group("Picture and sound")
        add(ui.item(null, "Resolution offered to iPhone and Mac", "Higher needs faster Wi-Fi", "${prefs.resolution}p") {
            choose("Resolution", listOf(720, 1080, 1440, 2160), prefs.resolution, { if (it == 2160) "4K (2160p)" else "${it}p" }) { apply { prefs.resolution = it } }
        })
        add(toggle("HEVC", "Better quality above 1080p, on devices that support it", prefs.hevc) { apply { prefs.hevc = it } })
        add(ui.item(null, "Delay", "Raise it if the picture or sound stutters; lower it for games", "${prefs.delayMs} ms") {
            choose("Delay", listOf(40, 70, 100, 150, 250, 400), prefs.delayMs, { "$it ms" + when (it) { 40 -> " (games)"; 100 -> " (balanced)"; 400 -> " (weak Wi-Fi)"; else -> "" } }) { prefs.delayMs = it }
        })
        add(toggle("Fill the screen", "Crops the picture instead of showing black bars", prefs.fill) { prefs.fill = it })
        add(toggle("Hardware decoding", "Keep this on unless the picture is damaged", prefs.hardware) { prefs.hardware = it })
        add(ui.item(null, "Screens at once", "How many devices can share side by side", prefs.maxScreens.toString()) { choose("Screens at once", listOf(1, 2, 3, 4), prefs.maxScreens, { "$it" }) { prefs.maxScreens = it } })
        add(toggle("Show connection speed", "For a few seconds when a screen appears", prefs.showSpeed) { prefs.showSpeed = it })
        add(ui.item(null, "Recording quality", null, "${prefs.recordHeight}p") { choose("Recording quality", listOf(480, 720, 1080), prefs.recordHeight, { "${it}p" }) { prefs.recordHeight = it } })

        group("Running")
        add(toggle("Keep music playing", "When you leave the player", prefs.keepPlaying) { prefs.keepPlaying = it })
        add(toggle("Stay ready in the background", "Receive while other apps are open", prefs.background) { prefs.background = it })
        add(toggle("Start with the device", "Ready as soon as the TV is on", prefs.startOnBoot) { prefs.startOnBoot = it })
        if (Build.VERSION.SDK_INT >= 29 && !android.provider.Settings.canDrawOverlays(this)) add(ui.item(null, "Open by itself over other apps", "Android needs your permission for this. If nothing opens, see Help › Fire TV.", "Allow") {
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName"))) }
                .onFailure { helpFor = "firetv"; section = Section.HELP; refresh() }
        })
        add(ui.item(null, "Proxy for internet video", "Address and port, such as 10.0.0.5:3128. Leave empty for none.", prefs.proxy.ifEmpty { "None" }) {
            ask("Proxy", prefs.proxy, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI) { v -> prefs.proxy = v; app.applyProxy(); refresh() }
        })
        add(ui.item(null, "Clear history", null, app.history.entries().size.toString()) { app.history.clear(); refresh() })
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        page.addView(ui.text("AirCast $version. Free software under the GNU GPL v3, built on UxPlay, OpenSSL, libplist and Media3.", 14f, ui.muted).apply { setPadding(ui.dp(4), ui.dp(18), 0, 0) })
        return page
    }

    // --- Help ---

    private class Guide(val name: String, val icon: Int, val steps: List<String>, val note: String = "")

    private fun guides(): Map<String, Guide> {
        val name = prefs.name
        val address = ReceiverService.webAddress ?: "the address on the home screen"
        return linkedMapOf(
            "iphone" to Guide("iPhone or iPad", R.drawable.ic_phone, listOf("Connect it to the same Wi-Fi as this device.", "Open Control Centre: swipe down from the top right corner.", "Tap Screen Mirroring, the two overlapping rectangles.", "Choose “$name”."),
                "To send only a video or a song, tap the AirPlay button inside the app instead. Films from services such as Netflix show a black picture when mirrored, because those apps block it."),
            "mac" to Guide("Mac", R.drawable.ic_tv, listOf("Connect it to the same Wi-Fi.", "Open Control Centre in the menu bar.", "Choose Screen Mirroring, then “$name”.")),
            "android" to Guide("Android phone", R.drawable.ic_phone, listOf("Install the same AirCast app on the phone.", "Open it and stay on Share.", "Choose “$name”, then allow screen capture.", "The first time, say yes on the TV."),
                "The Cast button in Google's apps only accepts devices certified by Google, so AirCast cannot appear there. For videos, photos and music, any DLNA app such as BubbleUPnP or VLC can also send to “$name”."),
            "windows" to Guide("Windows, Chromebook or Linux", R.drawable.ic_tv, listOf("Open Chrome or Edge.", "Go to $address", "Follow the link. The browser warns about the certificate: choose Advanced, then Proceed. It is this device's own, so no public authority can vouch for it.", "Choose Share screen and pick what to show.")),
            "firetv" to Guide("Opening by itself on Fire TV", R.drawable.ic_settings, listOf("On the Fire TV: Settings › My Fire TV › About, press OK on the name seven times, then turn on ADB debugging under Developer options.", "On a computer with adb: adb connect ${ReceiverService.findNetwork(this)?.address?.hostAddress ?: "TV-ADDRESS"}", "Then: adb shell appops set com.aircast.app SYSTEM_ALERT_WINDOW allow"),
                "Without this, casting works whenever AirCast is open on the TV."),
            "trouble" to Guide("Something is not working", R.drawable.ic_help, listOf("The name does not appear: check that both devices use the same Wi-Fi, not a guest network, and that no VPN is on.", "The picture stutters: use 5 GHz Wi-Fi, or raise Delay in Settings.", "Sound without picture: turn off Hardware decoding in Settings and try again.", "It stopped working: disconnect, close AirCast and open it again.")),
        )
    }

    private fun help(): LinearLayout {
        val guides = guides()
        val g = guides[helpFor]
        val page = ui.column(gap = 12)
        if (g == null) {
            page.addView(title("What are you sharing from?"))
            guides.forEach { (key, guide) -> page.addView(ui.item(guide.icon, guide.name) { helpFor = key; refresh(); content.post { firstFocusable(content)?.requestFocus() } }, Ui.wide()) }
            return page
        }
        page.addView(title(g.name))
        val steps = ui.column(gap = 14)
        g.steps.forEachIndexed { i, s ->
            steps.addView(LinearLayout(this).apply {
                addView(ui.text("${i + 1}", 20f, ui.accent, 700), LinearLayout.LayoutParams(ui.dp(34), WRAP_CONTENT))
                addView(ui.text(s, 19f), Ui.share())
            })
        }
        if (g.note.isNotEmpty()) steps.addView(ui.text(g.note, 16f, ui.muted).apply { setPadding(0, ui.dp(8), 0, 0) })
        val address = ReceiverService.webAddress
        if (helpFor == "windows" && address != null) page.addView(LinearLayout(this).apply {
            orientation = if (ui.compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            addView(steps, if (ui.compact) Ui.wide() else Ui.share())
            addView(ui.qr("http://$address", 200).apply { (layoutParams as LinearLayout.LayoutParams).apply { marginStart = ui.dp(if (ui.compact) 0 else 32); topMargin = ui.dp(if (ui.compact) 16 else 0) } })
        }, Ui.wide()) else page.addView(steps, Ui.wide())
        page.addView(ui.button("Other devices") { helpFor = null; refresh(); if (App.isTv) content.post { firstFocusable(content)?.requestFocus() } }.fit())
        return page
    }

    // --- Back steps out one level at a time ---

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK && com.aircast.app.Prompts.request == null) {
            val inner = (section == Section.HELP && helpFor != null) || (section == Section.MEDIA && browser?.atTop == false)
            val outer = section != sections.first()
            if (inner || outer) {
                if (e.action == KeyEvent.ACTION_UP) {
                    if (!inner) { open(sections.first()); tabs[section]?.requestFocus() }
                    else { if (section == Section.HELP) { helpFor = null; refresh() } else browser?.back(); if (App.isTv) content.post { firstFocusable(content)?.requestFocus() } }
                }
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }
}
