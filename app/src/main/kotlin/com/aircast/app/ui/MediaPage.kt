package com.aircast.app.ui

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.View
import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.Networks
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.ShareCode
import com.aircast.app.media.Hub
import com.aircast.app.media.Recordings
import com.aircast.app.media.Subtitles
import com.aircast.core.DlnaServer
import com.aircast.core.MediaItemInfo
import com.aircast.core.MediaKind
import java.io.File

/** Recordings, files on this device, and media servers on the network. */
class MediaPage(host: MainActivity, topic: String? = null) : ColumnPage(host) {
    private sealed interface Place { val title: String }
    private data object Top : Place { override val title = "Media" }
    private data object RecordingList : Place { override val title = "Recordings" }
    private data object SubtitleList : Place { override val title = "Subtitles" }
    private class Stored(override val title: String, val kind: MediaKind) : Place
    private class Remote(override val title: String, val server: DlnaServer, val folder: String) : Place

    private val path = ArrayList<Place>().apply {
        add(when (topic) {
            RECORDINGS -> RecordingList
            "subtitles" -> SubtitleList
            "videos" -> Stored("Videos", MediaKind.VIDEO)
            "music" -> Stored("Music", MediaKind.AUDIO)
            "photos" -> Stored("Photos", MediaKind.IMAGE)
            else -> Top
        })
    }
    private val servers = LinkedHashMap<String, DlnaServer>()
    private var searched = false
    private var searching = false
    private var loading = false
    private var problem: String? = null
    private var entries: List<DlnaServer.Entry> = emptyList()
    private var stored: List<MediaItemInfo> = emptyList()
    private var shown = PAGE

    private val atTop get() = path.last() === Top
    override val canGoBack get() = path.size > 1
    override fun back(): Boolean {
        if (!canGoBack) return false
        path.removeAt(path.size - 1)
        enter()
        return true
    }

    override fun close() = ShareCode.close()

    private fun go(p: Place) { path += p; enter() }

    private fun enter() {
        ShareCode.close()
        problem = null; entries = emptyList(); stored = emptyList(); shown = PAGE; loadedOnce = false; loading = false
        when (val p = path.last()) {
            is Stored -> if (allowed(p.kind)) { loadedOnce = true; load({ query(p.kind) }) { stored = it } } else ask(needed(p.kind))
            is Remote -> load({ p.server.browse(p.folder) }) { entries = it }
            else -> {}
        }
        renew()
        host.focusPage()
    }

    /** A slow folder may answer when another one is open already. Its list must not appear there. */
    private fun <T> load(fetch: () -> T, done: (T) -> Unit) {
        val at = path.last()
        loading = true
        App.background {
            val result = runCatching(fetch)
            App.ui {
                if (path.last() !== at) return@ui
                loading = false
                result.onSuccess(done).onFailure { problem = "This folder could not be opened. ${it.message.orEmpty()}" }
                host.refresh()
                host.focusPage()
            }
        }
    }

    private fun findServers() {
        if (searched) return
        searched = true; searching = true
        App.background {
            runCatching { DlnaServer.discover(Networks.find(app)?.address) { s -> App.ui { servers[s.id] = s; if (atTop) host.refresh() } } }
            App.ui { searching = false; if (atTop) host.refresh() }
        }
    }

    override fun build(): LinearLayout {
        val page = ui.column(heading(path.last().title), gap = 10)
        var list: LinearLayout? = null
        fun add(icon: Int?, title: String, detail: String? = null, value: String? = null, action: () -> Unit) {
            val group = list ?: ui.group().also { list = it; page.addView(it, Ui.wide()) }
            group.addView(ui.line(icon, title, detail, value, onClick = action), Ui.wide())
        }
        fun more(total: Int) { if (total > shown) add(null, "Show more", "${total - shown} left") { shown += PAGE; refresh() } }
        fun empty(icon: Int, name: String, detail: String, action: View? = null) = page.addView(ui.empty(icon, name, detail, action), Ui.wide(1f))
        fun say(text: String) = page.addView(ui.text(text, 17f, ui.muted))
        problem?.let { page.addView(ui.text(it, 16f, ui.danger)) }
        if (loading) { say("Loading…"); return page }
        when (val p = path.last()) {
            Top -> {
                findServers()
                page.addView(ui.row(gap = 12).apply {
                    fun kind(icon: Int, name: String, kind: MediaKind) = addView(ui.poster(icon, name, tall = if (ui.compact) 112 else 132) { go(Stored(name, kind)) }, Ui.share())
                    kind(R.drawable.ic_movie, "Videos", MediaKind.VIDEO); kind(R.drawable.ic_music, "Music", MediaKind.AUDIO); kind(R.drawable.ic_image, "Photos", MediaKind.IMAGE)
                }, Ui.wide())
                add(R.drawable.ic_record, "Recordings", "Screens you recorded", Recordings.list().size.toString()) { go(RecordingList) }
                add(R.drawable.ic_captions, "Subtitles", "Used when a video has the same name", Subtitles.list().size.toString()) { go(SubtitleList) }
                page.addView(ui.section("Media servers on this network")); list = null
                servers.values.forEach { s -> add(R.drawable.ic_server, s.name) { go(Remote(s.name, s, "0")) } }
                if (servers.isEmpty()) page.addView(ui.card(ui.text(if (searching) "Searching…" else "None found. Computers and drives running Plex, Jellyfin or another DLNA server appear here.", 15f, ui.muted)), Ui.wide())
            }
            RecordingList -> {
                val files = Recordings.list()
                if (files.isEmpty()) empty(R.drawable.ic_record, "Nothing recorded yet", if (App.isTv) "While a screen is showing, press OK and choose Record." else "While a screen is showing, tap it and choose Record.",
                    ui.button("Choose the quality") { Choices(host).recording.ask(host) })
                files.forEach { f -> add(R.drawable.ic_movie, f.nameWithoutExtension, size(f)) { recording(f) } }
                if (files.isNotEmpty()) transfer(page, "To copy recordings to a phone or computer")
            }
            SubtitleList -> {
                val files = Subtitles.list()
                files.forEach { f -> add(R.drawable.ic_captions, f.name) { confirm("Delete “${f.name}”?") { f.delete() } } }
                transfer(page, "To add subtitle files (.srt, .vtt, .ass)")
            }
            is Stored -> when {
                !allowed(p.kind) -> empty(R.drawable.ic_lock, "May AirCast see your ${p.title.lowercase()}?", "Android asks for this once. Nothing leaves this device unless you play it on another one.",
                    ui.button("Allow", primary = true) { ask(needed(p.kind)) })
                stored.isEmpty() -> { if (!loadedOnce) { loadedOnce = true; load({ query(p.kind) }) { stored = it }; say("Loading…") } else empty(icon(p.kind), "No ${p.title.lowercase()} here", "Files in this device's storage are listed on this page.") }
                else -> { stored.take(shown).forEach { m -> add(icon(m.kind), m.title, detail(m)) { play(m) } }; more(stored.size) }
            }
            is Remote -> {
                if (entries.isEmpty() && problem == null) empty(R.drawable.ic_folder, "This folder is empty", "Go back to choose another one.")
                entries.take(shown).forEach { e ->
                    when (e) {
                        is DlnaServer.Folder -> add(R.drawable.ic_folder, e.title, value = if (e.count >= 0) e.count.toString() else null) { go(Remote(e.title, p.server, e.id)) }
                        is DlnaServer.Item -> add(icon(e.media.kind), e.title.ifEmpty { "Untitled" }, detail(e.media)) { play(e.media) }
                    }
                }
                more(entries.size)
            }
        }
        return page
    }

    private var loadedOnce = false

    private fun play(m: MediaItemInfo) = Hub.media.play(m)

    /** Shows where to go in a browser; the code works only while this list is open. */
    private fun transfer(page: LinearLayout, what: String) {
        val address = ReceiverService.webAddress?.takeIf { ReceiverService.secureAddress != null }
        if (address == null) { page.addView(ui.text("$what, turn on receiving and “Android and browsers” in Settings.", 16f, ui.muted)); return }
        val code = ShareCode.code ?: ShareCode.open()
        page.addView(ui.card(ui.text(what, 16f, ui.muted), ui.text("Open $address, choose Files, and enter $code", 20f, weight = 500),
            ui.text("The code stops working when you leave this list.", 14f, ui.muted)), Ui.wide().apply { topMargin = ui.dp(10) })
    }

    private fun recording(f: File) {
        val sheet = host.sheet.options(f.nameWithoutExtension, size(f))
        sheet.add(Sheet.Option("Play", icon = R.drawable.ic_movie)) { play(MediaItemInfo(Uri.fromFile(f).toString(), f.nameWithoutExtension, MediaKind.VIDEO, "video/mp4")) }
        sheet.add(Sheet.Option("Save to the public Movies folder", icon = R.drawable.ic_folder)) { export(f) }
        sheet.add(Sheet.Option("Delete", icon = R.drawable.ic_trash)) { confirm("Delete this recording?") { f.delete() } }
    }

    private fun export(f: File) {
        if (Build.VERSION.SDK_INT < 29 && host.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            ask(Manifest.permission.WRITE_EXTERNAL_STORAGE); return
        }
        app.say("Saving…")
        App.background {
            val ok = runCatching { Recordings.export(f) }.isSuccess
            App.ui { app.say(if (ok) "Saved in Movies/AirCast" else "Could not save it. Is the storage full?") }
        }
    }

    private fun confirm(question: String, action: () -> Unit) = host.sheet.confirm(question, null, "Delete", "Keep") { action(); refresh() }

    private fun ask(permission: String) = host.requestPermissions(arrayOf(permission), FILES)

    private fun icon(k: MediaKind) = when (k) { MediaKind.VIDEO -> R.drawable.ic_movie; MediaKind.AUDIO -> R.drawable.ic_music; MediaKind.IMAGE -> R.drawable.ic_image }
    private fun size(f: File) = "%.1f MB".format(f.length() / 1e6)
    private fun detail(m: MediaItemInfo) = listOfNotNull(m.artist.ifEmpty { null }, if (m.durationMs > 0) Ui.clock(m.durationMs) else null).joinToString(" · ")

    private fun needed(k: MediaKind) = if (Build.VERSION.SDK_INT < 33) Manifest.permission.READ_EXTERNAL_STORAGE else when (k) {
        MediaKind.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO; MediaKind.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO; MediaKind.IMAGE -> Manifest.permission.READ_MEDIA_IMAGES
    }
    private fun allowed(k: MediaKind) = host.checkSelfPermission(needed(k)) == PackageManager.PERMISSION_GRANTED

    private fun query(kind: MediaKind): List<MediaItemInfo> {
        val table = when (kind) {
            MediaKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            MediaKind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            MediaKind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val timed = kind != MediaKind.IMAGE
        val columns = mutableListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE)
        if (timed) columns += "duration"
        if (kind == MediaKind.AUDIO) columns += listOf("title", "artist")
        val out = ArrayList<MediaItemInfo>()
        host.contentResolver.query(table, columns.toTypedArray(), null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
            while (c.moveToNext() && out.size < 5000) out += MediaItemInfo(
                url = ContentUris.withAppendedId(table, c.getLong(0)).toString(),
                title = (if (kind == MediaKind.AUDIO) c.getString(4) else null) ?: c.getString(1) ?: "Untitled",
                kind = kind, mime = c.getString(2),
                artist = (if (kind == MediaKind.AUDIO) c.getString(5) else null)?.takeIf { it != "<unknown>" }.orEmpty(),
                durationMs = if (timed) c.getLong(3) else 0)
        }
        return out
    }

    companion object {
        const val FILES = 3
        const val RECORDINGS = "recordings"
        private const val PAGE = 60
    }
}
