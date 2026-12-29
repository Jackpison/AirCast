package com.aircast.app.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.aircast.app.App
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
class MediaBrowser(
    private val activity: Activity,
    private val ui: Ui,
    private val permission: (Array<String>) -> Unit,
    private val refresh: () -> Unit,
) {
    private sealed interface Place { val title: String }
    private data object Top : Place { override val title = "Media" }
    private data object RecordingList : Place { override val title = "Recordings" }
    private data object SubtitleList : Place { override val title = "Subtitles" }
    private class Stored(override val title: String, val kind: MediaKind) : Place
    private class Remote(override val title: String, val server: DlnaServer, val folder: String) : Place

    private val path = ArrayList<Place>().apply { add(Top) }
    private val servers = LinkedHashMap<String, DlnaServer>()
    private var searched = false
    private var searching = false
    private var loading = false
    private var problem: String? = null
    private var entries: List<DlnaServer.Entry> = emptyList()
    private var stored: List<MediaItemInfo> = emptyList()
    private var shown = PAGE

    val atTop get() = path.size == 1
    val title get() = path.last().title

    fun back() { path.removeAt(path.size - 1); enter() }

    private fun go(p: Place) { path += p; enter() }

    private fun enter() {
        ShareCode.close()
        problem = null; entries = emptyList(); stored = emptyList(); shown = PAGE; loadedOnce = false; loading = false
        when (val p = path.last()) {
            is Stored -> if (allowed(p.kind)) { loadedOnce = true; load { stored = query(p.kind) } } else permission(arrayOf(needed(p.kind)))
            is Remote -> load { entries = p.server.browse(p.folder) }
            else -> {}
        }
        refresh()
    }

    private fun load(block: () -> Unit) {
        val at = path.last()
        loading = true
        App.background {
            val e = runCatching(block).exceptionOrNull()
            App.ui {
                if (path.last() !== at) return@ui
                loading = false
                if (e != null) problem = "This folder could not be opened. ${e.message.orEmpty()}"
                refresh()
            }
        }
    }

    private fun findServers() {
        if (searched) return
        searched = true; searching = true
        App.background {
            runCatching { DlnaServer.discover(ReceiverService.findNetwork(activity)?.address) { s -> App.ui { servers[s.id] = s; if (atTop) refresh() } } }
            App.ui { searching = false; if (atTop) refresh() }
        }
    }

    fun build(heading: TextView): LinearLayout {
        val page = ui.column(heading, gap = 10)
        fun add(icon: Int, title: String, detail: String? = null, value: String? = null, action: () -> Unit) = page.addView(ui.item(icon, title, detail, value, action), Ui.wide())
        fun say(text: String) = page.addView(ui.text(text, 17f, ui.muted))
        problem?.let { page.addView(ui.text(it, 16f, ui.danger)) }
        if (loading) { say("Loading…"); return page }
        when (val p = path.last()) {
            Top -> {
                findServers()
                add(R.drawable.ic_record, "Recordings", "Screens you recorded on this device", Recordings.list().size.toString()) { go(RecordingList) }
                add(R.drawable.ic_movie, "Videos", "On this device") { go(Stored("Videos", MediaKind.VIDEO)) }
                add(R.drawable.ic_music, "Music", "On this device") { go(Stored("Music", MediaKind.AUDIO)) }
                add(R.drawable.ic_image, "Photos", "On this device") { go(Stored("Photos", MediaKind.IMAGE)) }
                add(R.drawable.ic_captions, "Subtitles", "Used when a video has the same name", Subtitles.list().size.toString()) { go(SubtitleList) }
                page.addView(ui.text("Media servers on this network", 15f, ui.accent, 500).apply { setPadding(ui.dp(4), ui.dp(16), 0, 0) })
                servers.values.forEach { s -> add(R.drawable.ic_server, s.name) { go(Remote(s.name, s, "0")) } }
                if (servers.isEmpty()) say(if (searching) "Searching…" else "None found. Computers and drives running Plex, Jellyfin or another DLNA server appear here.")
            }
            RecordingList -> {
                val files = Recordings.list()
                if (files.isEmpty()) say("Nothing recorded yet. While a screen is showing, press OK and choose Record.")
                files.forEach { f -> add(R.drawable.ic_movie, f.nameWithoutExtension, size(f)) { recording(f) } }
                if (files.isNotEmpty()) transfer(page, "To copy recordings to a phone or computer")
            }
            SubtitleList -> {
                val files = Subtitles.list()
                files.forEach { f -> add(R.drawable.ic_captions, f.name) { confirm("Delete “${f.name}”?") { f.delete() } } }
                transfer(page, "To add subtitle files (.srt, .vtt, .ass)")
            }
            is Stored -> when {
                !allowed(p.kind) -> {
                    say("AirCast needs permission to see your ${p.title.lowercase()}.")
                    page.addView(ui.button("Allow", primary = true) { permission(arrayOf(needed(p.kind))) }, Ui.wide())
                }
                stored.isEmpty() -> { if (!loadedOnce) { loadedOnce = true; load { stored = query(p.kind) }; say("Loading…") } else say("No ${p.title.lowercase()} on this device.") }
                else -> { stored.take(shown).forEach { m -> add(icon(m.kind), m.title, detail(m)) { play(m) } }; more(page, stored.size) }
            }
            is Remote -> {
                if (entries.isEmpty() && problem == null) say("This folder is empty.")
                entries.take(shown).forEach { e ->
                    when (e) {
                        is DlnaServer.Folder -> add(R.drawable.ic_folder, e.title, value = if (e.count >= 0) e.count.toString() else null) { go(Remote(e.title, p.server, e.id)) }
                        is DlnaServer.Item -> add(icon(e.media.kind), e.title.ifEmpty { "Untitled" }, detail(e.media)) { play(e.media) }
                    }
                }
                more(page, entries.size)
            }
        }
        return page
    }

    private var loadedOnce = false

    private fun more(page: LinearLayout, total: Int) {
        if (total > shown) page.addView(ui.item(null, "Show more", "${total - shown} left") { shown += PAGE; refresh() }, Ui.wide())
    }

    private fun play(m: MediaItemInfo) { Hub.media.onEnded = null; Hub.media.onClosedHere = null; Hub.media.play(m, 0) }

    /** Shows where to go in a browser; the code works only while this list is open. */
    private fun transfer(page: LinearLayout, what: String) {
        val address = ReceiverService.webAddress?.takeIf { ReceiverService.secureAddress != null }
        if (address == null) { page.addView(ui.text("$what, turn on receiving and “AirCast app and browsers” in Settings.", 16f, ui.muted)); return }
        val code = ShareCode.code ?: ShareCode.open()
        page.addView(ui.card(ui.text(what, 16f, ui.muted), ui.text("Open $address, choose Files, and enter $code", 20f, weight = 500),
            ui.text("The code stops working when you leave this list.", 14f, ui.muted)), Ui.wide().apply { topMargin = ui.dp(10) })
    }

    private fun recording(f: File) {
        AlertDialog.Builder(activity).setTitle(f.nameWithoutExtension).setItems(arrayOf("Play", "Save to the public Movies folder", "Delete")) { _, i ->
            when (i) {
                0 -> play(MediaItemInfo(Uri.fromFile(f).toString(), f.nameWithoutExtension, MediaKind.VIDEO, "video/mp4"))
                1 -> export(f)
                2 -> confirm("Delete this recording?") { f.delete() }
            }
        }.show()
    }

    private fun export(f: File) {
        if (Build.VERSION.SDK_INT < 29 && activity.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            permission(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE)); return
        }
        toast("Saving…")
        App.background {
            val ok = runCatching { Recordings.export(f) }.isSuccess
            App.ui { toast(if (ok) "Saved in Movies/AirCast" else "Could not save it. Is the storage full?") }
        }
    }

    private fun confirm(question: String, action: () -> Unit) {
        AlertDialog.Builder(activity).setTitle(question).setPositiveButton("Delete") { _, _ -> action(); refresh() }.setNegativeButton("Keep", null).show()
    }

    private fun toast(s: String) = Toast.makeText(activity, s, Toast.LENGTH_LONG).show()

    private fun icon(k: MediaKind) = when (k) { MediaKind.VIDEO -> R.drawable.ic_movie; MediaKind.AUDIO -> R.drawable.ic_music; MediaKind.IMAGE -> R.drawable.ic_image }
    private fun size(f: File) = "%.1f MB".format(f.length() / 1e6)
    private fun detail(m: MediaItemInfo) = listOfNotNull(m.artist.ifEmpty { null }, if (m.durationMs > 0) "%d:%02d".format(m.durationMs / 60_000, m.durationMs / 1000 % 60) else null).joinToString(" · ")

    private fun needed(k: MediaKind) = if (Build.VERSION.SDK_INT < 33) Manifest.permission.READ_EXTERNAL_STORAGE else when (k) {
        MediaKind.VIDEO -> Manifest.permission.READ_MEDIA_VIDEO; MediaKind.AUDIO -> Manifest.permission.READ_MEDIA_AUDIO; MediaKind.IMAGE -> Manifest.permission.READ_MEDIA_IMAGES
    }
    private fun allowed(k: MediaKind) = activity.checkSelfPermission(needed(k)) == PackageManager.PERMISSION_GRANTED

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
        activity.contentResolver.query(table, columns.toTypedArray(), null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
            while (c.moveToNext() && out.size < 5000) out += MediaItemInfo(
                url = ContentUris.withAppendedId(table, c.getLong(0)).toString(),
                title = (if (kind == MediaKind.AUDIO) c.getString(4) else null) ?: c.getString(1) ?: "Untitled",
                kind = kind, mime = c.getString(2),
                artist = (if (kind == MediaKind.AUDIO) c.getString(5) else null)?.takeIf { it != "<unknown>" }.orEmpty(),
                durationMs = if (timed) c.getLong(3) else 0)
        }
        return out
    }

    private companion object { const val PAGE = 60 }
}
