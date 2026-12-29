package com.aircast.app.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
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
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.aircast.app.App
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.media.Hub
import com.aircast.app.media.MirrorSession
import com.aircast.app.media.Subtitles
import com.aircast.app.send.Tv
import com.aircast.core.MediaKind
import com.aircast.core.ScreenLayout
import java.net.URL
import java.util.concurrent.CompletableFuture

/** Shows whatever is being sent: up to four live screens, a video, music, or a photo. */
class PlayerActivity : PromptActivity(), Hub.Listener, MirrorSession.View {
    private val prefs get() = App.instance.prefs
    private lateinit var stage: FrameLayout
    private lateinit var info: TextView
    private lateinit var note: TextView
    private lateinit var bar: LinearLayout
    private lateinit var label: TextView
    private val tiles = LinkedHashMap<MirrorSession, SurfaceView>()
    private var selected: MirrorSession? = null
    private var mediaView: View? = null
    private var mediaShown: Any? = null
    private var progress: (() -> Unit)? = null
    private var backAt = 0L
    private var started = false

    private val hideBar = Runnable { setBar(false) }
    private val hideNote = Runnable { note.visibility = View.GONE }
    private var infoUntil = 0L
    private val tick = object : Runnable {
        override fun run() { updateInfo(); progress?.invoke(); App.later(1000, this) }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root.setBackgroundColor(Color.BLACK)
        stage = FrameLayout(this)
        info = ui.text("", 15f).apply { background = ui.box(Color.argb(200, 28, 31, 34), 12); setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(10)) }
        note = ui.text("", 17f, ui.onAccent, 500).apply { background = ui.box(ui.cream, 12); setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12)); visibility = View.GONE }
        bar = ui.row(gap = 14).apply { gravity = Gravity.CENTER }
        label = ui.text("", 15f, weight = 500).apply { gravity = Gravity.CENTER; setShadowLayer(8f, 0f, 1f, Color.BLACK) }
        root.addView(stage, Ui.fill())
        root.addView(info, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(0, ui.dp(27), ui.dp(32), 0) })
        root.addView(note, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = ui.dp(27) })
        root.addView(ui.column(bar, label, gap = 8).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = ui.dp(30) })
        setBar(false)
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) tapped(e.x, e.y); true }
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) stage.post { arrange() } }
    }

    override fun onStart() {
        super.onStart()
        started = true
        fullScreen()
        Hub.listen(this)
        App.later(0, tick)
        onHubChanged()
    }

    override fun onStop() {
        super.onStop()
        started = false
        App.cancel(tick)
        Hub.unlisten(this)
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
        if (!started) return
        val live = Hub.mirrors
        for (gone in tiles.keys - live.toSet()) { gone.view = null; stage.removeView(tiles.remove(gone)) }
        for (s in live) if (s !in tiles) addTile(s)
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
        if (bar.visibility == View.VISIBLE) fillBar()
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
        val areas = ScreenLayout.arrange(sessions.size, sessions.map { it.aspect }, stage.width, stage.height)
        sessions.forEachIndexed { i, s ->
            val t = areas[i]
            val a = s.aspect
            var w = minOf(t.width.toFloat(), t.height * a)
            var h = w / a
            if (prefs.fill && sessions.size == 1) { val k = maxOf(t.width / w, t.height / h); w *= k; h *= k }
            val p = FrameLayout.LayoutParams(w.toInt(), h.toInt(), Gravity.TOP or Gravity.START)
            p.leftMargin = t.x + (t.width - p.width) / 2
            p.topMargin = t.y + (t.height - p.height) / 2
            val v = tiles.getValue(s)
            val old = v.layoutParams as FrameLayout.LayoutParams
            if (old.width != p.width || old.height != p.height || old.leftMargin != p.leftMargin || old.topMargin != p.topMargin) v.layoutParams = p
        }
    }

    override fun onPictureSize(session: MirrorSession) = arrange()
    override fun onChanged(session: MirrorSession) { if (bar.visibility == View.VISIBLE) fillBar() }
    override fun onMessage(text: String) = say(text)

    private fun say(text: String) {
        note.text = text
        note.visibility = View.VISIBLE
        App.cancel(hideNote); App.later(4500, hideNote)
    }

    private fun updateInfo() {
        val s = selected
        val recording = tiles.keys.any { it.recorder != null }
        val wanted = s != null && (bar.visibility == View.VISIBLE || recording || (prefs.showSpeed && System.currentTimeMillis() < infoUntil))
        info.visibility = if (wanted) View.VISIBLE else View.GONE
        if (s == null) return
        val (mbps, fps) = s.stats()
        val rec = s.recorder?.let { val t = (System.currentTimeMillis() - it.startedAt) / 1000; "   ● REC %d:%02d".format(t / 60, t % 60) } ?: ""
        info.text = "${s.name}\n${"%.1f".format(mbps)} Mbps  ·  $fps fps  ·  ${s.pictureWidth}×${s.pictureHeight}$rec"
    }

    // --- Controls for live screens ---

    private fun setBar(show: Boolean) {
        App.cancel(hideBar)
        val visible = show && tiles.isNotEmpty()
        (bar.parent as? View ?: bar).visibility = if (visible) View.VISIBLE else View.GONE
        bar.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            fillBar()
            bar.getChildAt(0)?.requestFocus()
            updateInfo()
            App.later(7000, hideBar)
        } else bar.removeAllViews()
    }

    private fun fillBar(): Unit = bar.keepFocusWhile {
        bar.removeAllViews()
        val s = selected ?: return@keepFocusWhile
        fun control(icon: Int, name: String, on: Boolean = false, action: () -> Unit) {
            val size = ui.dp(56)
            bar.addView(ImageView(this).apply {
                setImageResource(icon)
                contentDescription = name
                imageTintList = ui.swap(if (on) ui.accent else ui.cream, ui.onAccent)
                background = ui.states(ui.box(Color.argb(225, 42, 46, 50), 28), ui.box(ui.accent, 28))
                setPadding(ui.dp(15), ui.dp(15), ui.dp(15), ui.dp(15))
                ui.clickable(this) { App.cancel(hideBar); App.later(7000, hideBar); action() }
                val grow = onFocusChangeListener
                setOnFocusChangeListener { v, has -> grow.onFocusChange(v, has); if (has) label.text = name }
            }, LinearLayout.LayoutParams(size, size))
        }
        if (tiles.size > 1) {
            val all = tiles.keys.toList()
            val next = all[(all.indexOf(s) + 1) % all.size]
            control(R.drawable.ic_swap, "Switch to ${next.name}") { select(next) }
        }
        control(if (s.muted) R.drawable.ic_mute else R.drawable.ic_volume, if (s.muted) "Turn sound on" else "Mute", s.muted) { s.setMuted(!s.muted) }
        control(R.drawable.ic_zoom, if (prefs.fill) "Show the whole picture" else "Fill the screen", prefs.fill) { prefs.fill = !prefs.fill; arrange(); fillBar() }
        control(R.drawable.ic_rotate, "Rotate") { s.rotate() }
        control(R.drawable.ic_record, if (s.recorder != null) "Stop recording" else "Record", s.recorder != null) {
            if (s.recorder != null) s.stopRecording() else s.startRecording()
        }
        control(R.drawable.ic_copy, s.relay?.let { "Stop sending to ${it.tv}" } ?: "Send to another TV", s.relay != null) {
            if (s.relay != null) s.stopRelay() else chooseTv(s)
        }
        control(R.drawable.ic_stop, "Disconnect ${s.name}") { s.end() }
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
        if (hit != null && hit !== selected) { select(hit); setBar(true) } else setBar(bar.visibility != View.VISIBLE)
    }

    private fun chooseTv(s: MirrorSession) {
        setBar(false)
        val found = ArrayList<Tv>()
        val names = android.widget.ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        val dialog = AlertDialog.Builder(this).setTitle("Looking for other AirCast TVs…").setAdapter(names) { _, i -> found.getOrNull(i)?.let { relayTo(s, it) } }
            .setNegativeButton("Cancel", null).create()
        dialog.show()
        App.background {
            runCatching { Tv.search(ReceiverService.findNetwork(this)?.address) { tv -> App.ui { found += tv; names.add(tv.name) } } }
            App.ui { if (dialog.isShowing) dialog.setTitle(if (found.isEmpty()) "No other AirCast TV was found on this network" else "Send to") }
        }
    }

    private fun relayTo(s: MirrorSession, tv: Tv) {
        say("Connecting to ${tv.name}…")
        s.startRelay(tv.name, tv.host, tv.port, tv.id) { retry ->
            val answer = CompletableFuture<String?>()
            App.ui {
                val field = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER }
                AlertDialog.Builder(this).setTitle(if (retry) "Wrong PIN. Enter the one shown on ${tv.name}" else "Enter the PIN shown on ${tv.name}")
                    .setView(field).setPositiveButton("Connect") { _, _ -> answer.complete(field.text.toString()) }
                    .setOnDismissListener { answer.complete(null) }.show()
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
            val picture = runCatching { loadPicture(url) }.getOrNull()
            App.ui { if (mediaView === view) { if (picture != null) view.setImageBitmap(picture) else say("That photo could not be opened") } }
        }
    }

    private fun loadPicture(url: String): Bitmap? {
        val data = (if (url.startsWith("content:")) contentResolver.openInputStream(android.net.Uri.parse(url))!!
            else URL(url).openConnection().apply { connectTimeout = 5000; readTimeout = 15_000 }.getInputStream()).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > 60_000_000) return null }
            out.toByteArray()
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        o.inSampleSize = 1
        while (o.outWidth / o.inSampleSize > 3840 || o.outHeight / o.inSampleSize > 2160) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        val b = BitmapFactory.decodeByteArray(data, 0, data.size, o) ?: return null
        val turn = when (android.media.ExifInterface(data.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> return b }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(turn) }, true)
    }

    private var coverShown: ByteArray? = null

    private fun showMusic(n: Hub.NowPlaying) {
        if (mediaShown !== n) {
            val cover = ImageView(this).apply { id = R.id.music_cover; background = ui.box(ui.raised, 20); clipToOutline = true; scaleType = ImageView.ScaleType.CENTER_CROP }
            val words = ui.column(ui.text("", 34f, weight = 700, lines = 2).apply { id = R.id.music_title }, ui.text("", 21f, ui.muted, lines = 2).apply { id = R.id.music_artist },
                ui.text("", 16f, ui.muted).apply { id = R.id.music_time; setPadding(0, ui.dp(18), 0, 0) }, gap = 8)
            val side = ui.dp(if (ui.compact) 220 else 300)
            val box = LinearLayout(this).apply {
                orientation = if (ui.compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(ui.dp(48), ui.dp(27), ui.dp(48), ui.dp(27))
                addView(cover, LinearLayout.LayoutParams(side, side).apply { marginEnd = ui.dp(if (ui.compact) 0 else 44); bottomMargin = ui.dp(if (ui.compact) 24 else 0) })
                addView(words, LinearLayout.LayoutParams(ui.dp(if (ui.compact) 280 else 440), WRAP_CONTENT))
            }
            place(n, FrameLayout(this).apply { setBackgroundColor(ui.ground); addView(box, Ui.fill()) })
            coverShown = null
            cover.setImageResource(R.drawable.ic_music)
            progress = {
                val at = if (n.positionAt == 0L) 0 else (n.positionMs + System.nanoTime() / 1_000_000 - n.positionAt).coerceAtMost(n.durationMs)
                fun t(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
                box.findViewById<TextView>(R.id.music_time)?.text = if (n.durationMs > 0) "${t(at)} / ${t(n.durationMs)}" else ""
            }
        }
        val v = mediaView!!
        v.findViewById<TextView>(R.id.music_title).text = n.track.title.ifEmpty { "Playing from ${n.from}" }
        v.findViewById<TextView>(R.id.music_artist).text = listOf(n.track.artist, n.track.album).filter { it.isNotEmpty() }.joinToString(" · ")
        val c = n.cover
        if (c !== coverShown) {
            coverShown = c
            val b = c?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            v.findViewById<ImageView>(R.id.music_cover).apply { if (b != null) setImageBitmap(b) else setImageResource(R.drawable.ic_music) }
        }
        progress?.invoke()
    }

    private fun chooseSubtitle() {
        val files = Subtitles.list()
        AlertDialog.Builder(this).setTitle(if (files.isEmpty()) "Add subtitle files under Media first" else "Subtitles")
            .setItems((listOf("No subtitle file") + files.map { it.nameWithoutExtension }).toTypedArray()) { _, i -> Hub.media.setSubtitle(files.getOrNull(i - 1)) }.show()
    }

    // --- Remote control ---

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        if (com.aircast.app.Prompts.request != null) return super.dispatchKeyEvent(e)
        if (tiles.isNotEmpty()) {
            val open = bar.visibility == View.VISIBLE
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
}
