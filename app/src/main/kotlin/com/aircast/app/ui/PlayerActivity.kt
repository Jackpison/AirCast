package com.aircast.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.aircast.app.App
import com.aircast.app.Networks
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.media.Hub
import com.aircast.app.media.MirrorSession
import com.aircast.app.media.Pictures
import com.aircast.app.media.Subtitles
import com.aircast.app.send.Tv
import com.aircast.core.MediaKind
import com.aircast.core.ScreenLayout
import java.util.concurrent.CompletableFuture

/** Shows whatever is being sent: up to four live screens, a video, music, or a photo. */
class PlayerActivity : PromptActivity(), Hub.Listener, MirrorSession.View {
    private val prefs get() = App.instance.prefs
    private lateinit var stage: FrameLayout
    private lateinit var info: TextView
    private lateinit var note: TextView
    private lateinit var bar: LinearLayout
    private lateinit var controls: View
    private var barShown = false
    private lateinit var label: TextView
    private val tiles = LinkedHashMap<MirrorSession, SurfaceView>()
    private var selected: MirrorSession? = null
    private var mediaView: View? = null
    private var mediaShown: Any? = null
    private var progress: (() -> Unit)? = null
    private var backAt = 0L
    private var hinted = false
    private var fillExplained = false

    private val hideBar = Runnable { setBar(false) }
    private val hideNote = Runnable { ui.fade(note, false) }
    private var infoUntil = 0L
    private var infoShown = false
    private val tick = object : Runnable {
        override fun run() { updateInfo(); progress?.invoke(); App.later(1000, this) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root.setBackgroundColor(Color.BLACK)
        stage = FrameLayout(this)
        info = ui.text("", 15f).apply { background = ui.box(Color.argb(215, 23, 23, 23), 14); setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10)) }
        note = ui.text("", 17f, ui.onAccent, 500).apply { background = ui.box(ui.cream, 12); setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12)); visibility = View.GONE }
        bar = ui.row(gap = 6).apply { gravity = Gravity.CENTER; background = ui.box(Color.argb(240, 23, 23, 23), 26); setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8)) }
        label = ui.text("", 17f, weight = 500).apply { gravity = Gravity.CENTER }
        root.addView(stage, Ui.fill())
        root.addView(info, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(0, ui.dp(27), ui.dp(32), 0) })
        root.addView(note, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(ui.dp(32), ui.dp(27), ui.dp(32), 0) })
        bar.layoutParams = Ui.hug()
        controls = ui.column(label, bar, gap = 12).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(Color.argb(220, 0, 0, 0), Color.TRANSPARENT))
            setPadding(0, ui.dp(70), 0, ui.dp(30))
            visibility = View.GONE
        }
        info.visibility = View.GONE
        root.addView(controls, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) tapped(e.x, e.y); true }
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) stage.post { arrange() } }
    }

    override fun onStart() {
        super.onStart()
        current = this
        fullScreen()
        Hub.listen(this)
        App.later(0, tick)
        onHubChanged()
    }

    override fun onStop() {
        super.onStop()
        App.cancel(tick); App.cancel(hideBar); App.cancel(hideNote)
        Hub.unlisten(this)
        // A newer player may have taken over already. What is playing belongs to it then.
        if (current !== this) { clearMedia(); return }
        current = null
        // A live picture nobody can see is just heat and battery. Music may carry on.
        tiles.keys.toList().forEach { it.view = null; it.end() }
        val m = Hub.media
        val music = m.item?.kind == MediaKind.AUDIO
        if (m.isActive && !(music && prefs.keepPlaying)) m.closeFromTv()
        if (Hub.nowPlaying != null && !prefs.keepPlaying) ReceiverService.running?.stopMusic()
        clearMedia()
        if (!isFinishing) finish()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); onHubChanged() }
    override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) fullScreen() }

    private fun fullScreen() {
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.hide(WindowInsets.Type.systemBars())
        else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    // --- What to show ---

    override fun onHubChanged() {
        if (current !== this) return
        val live = Hub.mirrors
        for (gone in tiles.keys - live.toSet()) { gone.view = null; stage.removeView(tiles.remove(gone)) }
        for (s in live) if (s !in tiles) addTile(s)
        if (live.isNotEmpty() && !hinted) { hinted = true; say(if (App.isTv) "Press OK for sound, recording, second TV and more" else "Tap for sound, recording, second TV and more") }
        if (selected !in tiles) selected = tiles.keys.lastOrNull()
        val media = Hub.media
        when {
            live.isNotEmpty() -> clearMedia()
            media.item != null -> showMedia()
            Hub.nowPlaying != null -> showMusic(Hub.nowPlaying!!)
            else -> {
                val error = media.error
                clearMedia()
                if (error == null) { finish(); return }
            }
        }
        media.error?.let { say(it) }
        arrange()
        if (barShown) fillBar()
    }

    private fun addTile(s: MirrorSession) {
        val v = SurfaceView(this)
        tiles[s] = v
        s.view = this
        infoUntil = System.currentTimeMillis() + 6000
        v.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) = Unit
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, height: Int) = s.attach(h.surface, w, height)
            override fun surfaceDestroyed(h: SurfaceHolder) = s.detach(h.surface)
        })
        stage.addView(v, FrameLayout.LayoutParams(1, 1))
    }

    private fun arrange() {
        if (tiles.isEmpty() || stage.width == 0) return
        val sessions = tiles.keys.toList()
        var cropped = false
        val areas = ScreenLayout.arrange(sessions.size, sessions.map { it.aspect }, stage.width, stage.height)
        sessions.forEachIndexed { i, s ->
            val t = areas[i]
            val a = s.aspect
            var w = minOf(t.width.toFloat(), t.height * a)
            var h = w / a
            if (prefs.fill && sessions.size == 1) { val k = maxOf(t.width / w, t.height / h); cropped = k > 1.03f; w *= k; h *= k }
            val p = FrameLayout.LayoutParams(w.toInt(), h.toInt(), Gravity.TOP or Gravity.START)
            p.leftMargin = t.x + (t.width - p.width) / 2
            p.topMargin = t.y + (t.height - p.height) / 2
            val v = tiles.getValue(s)
            val old = v.layoutParams as FrameLayout.LayoutParams
            if (old.width != p.width || old.height != p.height || old.leftMargin != p.leftMargin || old.topMargin != p.topMargin) v.layoutParams = p
        }
        if (cropped) explainFill()
    }

    /** A picture without its edges looks broken to somebody who forgot the setting, or never knew it. */
    private fun explainFill() {
        if (fillExplained) return
        fillExplained = true
        if (prefs.fillNotes >= 3) return // by now it is meant to be like this
        prefs.fillNotes++
        say("The edges are cut off to fill the screen. ${if (App.isTv) "Press OK" else "Tap"} and choose Fill to see everything", 8000)
    }

    override fun onPictureSize(session: MirrorSession) = arrange()
    override fun onChanged(session: MirrorSession) { if (barShown) fillBar() }
    override fun onMessage(text: String) = say(text)

    private fun say(text: String, ms: Long = 4500) {
        note.text = text
        ui.fade(note, true, from = -10)
        App.cancel(hideNote); App.later(ms, hideNote)
    }

    private fun updateInfo() {
        val s = selected
        val recording = tiles.keys.any { it.recorder != null }
        val wanted = s != null && (barShown || recording || (prefs.showSpeed && System.currentTimeMillis() < infoUntil))
        if (wanted != infoShown) { infoShown = wanted; ui.fade(info, wanted) }
        if (s == null) return
        val (mbps, fps) = s.stats()
        val rec = s.recorder?.let { "   ● REC ${Ui.clock(System.currentTimeMillis() - it.startedAt)}" } ?: ""
        info.text = "${s.name}\n${"%.1f".format(mbps)} Mbps  ·  $fps fps  ·  ${s.pictureWidth}×${s.pictureHeight}$rec"
    }

    // --- Controls for live screens ---

    private fun setBar(show: Boolean) {
        App.cancel(hideBar)
        val visible = show && tiles.isNotEmpty()
        val before = barShown
        barShown = visible
        // On their way out, the controls must not take the remote any more.
        bar.descendantFocusability = if (visible) android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS else android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        if (visible) {
            fillBar()
            if (!before) ui.fade(controls, true, from = 24)
            bar.getChildAt(0)?.requestFocus()
            updateInfo()
            App.later(7000, hideBar)
        } else if (before) { bar.findFocus()?.clearFocus(); ui.fade(controls, false, from = 24) { if (!barShown) bar.removeAllViews() } }
    }

    private fun fillBar(): Unit = bar.keepFocusWhile {
        bar.removeAllViews()
        val s = selected ?: return@keepFocusWhile
        fun control(icon: Int, short: String, name: String, on: Boolean = false, action: () -> Unit) {
            val color = ui.swap(if (on) ui.accent else ui.cream, ui.onAccent)
            bar.addView(ui.column(
                ImageView(this).apply { setImageResource(icon); imageTintList = color; isDuplicateParentStateEnabled = true; layoutParams = LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)) },
                ui.text(short, 13f, weight = 500, lines = 1).apply { gravity = Gravity.CENTER; setTextColor(color); isDuplicateParentStateEnabled = true }, gap = 5).apply {
                gravity = Gravity.CENTER
                contentDescription = name
                background = ui.states(ui.box(Color.TRANSPARENT, 12), ui.solid(12))
                setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(9))
                ui.clickable(this, onFocus = { label.text = name }) { App.cancel(hideBar); App.later(7000, hideBar); action() }
            }, LinearLayout.LayoutParams(ui.dp(if (ui.compact) 50 else 88), WRAP_CONTENT))
        }
        if (tiles.size > 1) {
            val all = tiles.keys.toList()
            val next = all[(all.indexOf(s) + 1) % all.size]
            control(R.drawable.ic_swap, "Switch", "Switch to ${next.name}") { select(next) }
        }
        control(if (s.muted) R.drawable.ic_mute else R.drawable.ic_volume, if (s.muted) "Unmute" else "Mute", if (s.muted) "Turn sound on" else "Turn sound off", s.muted) { s.setMuted(!s.muted) }
        control(R.drawable.ic_zoom, "Fill", if (prefs.fill) "Show the whole picture" else "Fill the screen", prefs.fill) { fillExplained = true; prefs.fill = !prefs.fill; arrange(); fillBar() }
        control(R.drawable.ic_rotate, "Rotate", "Rotate the picture") { s.rotate() }
        control(R.drawable.ic_record, if (s.recorder != null) "Stop" else "Record", if (s.recorder != null) "Stop recording" else "Record this screen", s.recorder != null) {
            if (s.recorder != null) s.stopRecording() else s.startRecording()
        }
        control(R.drawable.ic_copy, "Second TV", s.relay?.let { "Stop sending to ${it.tv}" } ?: "Send to another TV", s.relay != null) {
            if (s.relay != null) s.stopRelay() else chooseTv(s)
        }
        control(R.drawable.ic_stop, "End", "Disconnect ${s.name}") { s.end() }
    }

    private fun select(s: MirrorSession) {
        selected = s
        tiles.keys.forEach { it.setMuted(it !== s) }
        say("Sound and controls: ${s.name}")
        fillBar()
    }

    private fun tapped(x: Float, y: Float) {
        if (tiles.isEmpty()) return
        val hit = tiles.entries.firstOrNull { (_, v) -> x >= v.left && x < v.right && y >= v.top && y < v.bottom }?.key
        if (hit != null && hit !== selected) { select(hit); setBar(true) } else setBar(!barShown)
    }

    private fun chooseTv(s: MirrorSession) {
        setBar(false)
        val list = sheet.options("Looking for other AirCast TVs…")
        App.background {
            var count = 0
            runCatching {
                Tv.search(Networks.find(this)?.address) { tv ->
                    App.ui { count++; if (list.isOpen) list.add(Sheet.Option(tv.name, tv.host, R.drawable.ic_tv)) { relayTo(s, tv) } }
                }
            }
            App.ui { if (list.isOpen) list.title(if (count == 0) "No other AirCast TV was found" else "Send to") }
        }
    }

    private fun relayTo(s: MirrorSession, tv: Tv) {
        say("Connecting to ${tv.name}…")
        s.startRelay(tv.name, tv.host, tv.port, tv.id) { retry ->
            val answer = CompletableFuture<String?>()
            App.ui {
                if (isDestroyed) answer.complete(null)
                else sheet.ask(if (retry) "Wrong PIN" else "Enter the PIN", "", InputType.TYPE_CLASS_NUMBER, "It is shown on ${tv.name}.", "Connect", 4, { answer.complete(null) }) { answer.complete(it) }
            }
            answer.get()
        }
    }

    // --- Videos, music and photos ---

    private fun clearMedia() {
        progress = null
        (mediaView as? PlayerView)?.player = null
        mediaView?.let { stage.removeView(it) }
        mediaView = null
        mediaShown = null
    }

    private fun place(key: Any, view: View) {
        clearMedia()
        mediaShown = key
        mediaView = view
        stage.addView(view, Ui.fill())
    }

    @SuppressLint("InflateParams")
    @OptIn(UnstableApi::class)
    private fun showMedia() {
        val m = Hub.media
        val item = m.item!!
        if (item.kind == MediaKind.IMAGE) {
            if (mediaShown !== item) showPhoto(item.url)
            return
        }
        val player = m.player ?: return
        (mediaView as? PlayerView)?.let { if (it.player === player && mediaShown === item) return }
        place(item, PlayerView(this).apply {
            this.player = player
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setShowSubtitleButton(true)
            setShowNextButton(false); setShowPreviousButton(false)
            controllerAutoShow = item.kind == MediaKind.AUDIO
            controllerShowTimeoutMs = if (item.kind == MediaKind.AUDIO) 0 else 4000
            if (item.kind == MediaKind.AUDIO) defaultArtwork = getDrawable(R.drawable.ic_music)
            requestFocus()
        })
        if (item.kind == MediaKind.AUDIO && item.title.isNotEmpty()) say(listOf(item.title, item.artist).filter { it.isNotEmpty() }.joinToString(" · "))
    }

    private fun showPhoto(url: String) {
        val view = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        place(Hub.media.item!!, view)
        App.background {
            val picture = runCatching { Pictures.load(this, url) }.getOrNull()
            App.ui { if (mediaView === view) { if (picture != null) view.setImageBitmap(picture) else say("That photo could not be opened") } }
        }
    }

    private fun showMusic(n: Hub.NowPlaying) {
        val shown = mediaView as? MusicView ?: MusicView(ui).also { place(n, it) }
        mediaShown = n
        progress = { shown.tick(n) }
        shown.show(n)
    }

    private fun chooseSubtitle() {
        val files = Subtitles.list()
        val list = sheet.options("Subtitles", if (files.isEmpty()) "Add subtitle files under Media first." else null)
        list.add(Sheet.Option("No subtitle file")) { Hub.media.setSubtitle(null) }
        files.forEach { f -> list.add(Sheet.Option(f.nameWithoutExtension, icon = R.drawable.ic_captions)) { Hub.media.setSubtitle(f) } }
    }

    // --- Remote control ---

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (isCovered) return super.dispatchKeyEvent(e)
        if (tiles.isNotEmpty()) {
            val open = barShown
            when (e.keyCode) {
                KeyEvent.KEYCODE_BACK -> { if (!down) { if (open) setBar(false) else leave("Press Back again to disconnect") { tiles.keys.toList().forEach { it.end() } } }; return true }
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> { if (down && e.repeatCount == 0) setBar(!open); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (!open) { if (!down) setBar(true); return true }
                    App.cancel(hideBar); App.later(7000, hideBar)
                }
                KeyEvent.KEYCODE_MEDIA_STOP -> { if (down) selected?.end(); return true }
            }
            return super.dispatchKeyEvent(e)
        }
        val view = mediaView as? PlayerView
        when (e.keyCode) {
            KeyEvent.KEYCODE_BACK -> { if (!down) leaveMedia(view); return true }
            KeyEvent.KEYCODE_MENU -> { if (down && view != null && Hub.media.item?.kind == MediaKind.VIDEO) chooseSubtitle(); return true }
        }
        return view?.dispatchKeyEvent(e) == true || super.dispatchKeyEvent(e)
    }

    @OptIn(UnstableApi::class)
    private fun leaveMedia(view: PlayerView?) {
        if (view != null && view.isControllerFullyVisible && Hub.media.item?.kind == MediaKind.VIDEO) { view.hideController(); return }
        if (Hub.media.item?.kind != MediaKind.VIDEO) { finish(); return }
        leave("Press Back again to stop") { Hub.media.closeFromTv() }
    }

    private fun leave(hint: String, action: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - backAt < 3000) { action(); finish() } else { backAt = now; say(hint) }
    }

    private companion object { var current: PlayerActivity? = null }
}
