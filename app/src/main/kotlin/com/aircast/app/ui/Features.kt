package com.aircast.app.ui

import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.BuildConfig
import com.aircast.app.R
import com.aircast.app.ReceiverService
import com.aircast.app.Updater
import com.aircast.app.media.PictureLimits
import com.aircast.app.media.Recordings
import com.aircast.app.media.Subtitles
import com.aircast.app.ui.MainActivity.Section

/** One thing AirCast can do, with its present state. Choosing it does it, switches it, or shows how. */
class Feature(val icon: Int, val name: String, val detail: String, val value: String? = null, val on: Boolean? = null, val act: () -> Unit)

/** Everything AirCast can do, in one place. */
class Features(private val host: MainActivity) {
    private val app = App.instance
    private val prefs = app.prefs
    private val choices = Choices(host)

    private fun switch(icon: Int, name: String, detail: String, on: Boolean, restart: Boolean = false, set: (Boolean) -> Unit) = Feature(icon, name, detail, on = on) {
        set(!on)
        if (restart) ReceiverService.restart(host)
        host.refresh()
    }

    private fun pick(icon: Int, name: String, detail: String, choice: Choice<*>) = Feature(icon, name, detail, choice.value) { choice.ask(host) }

    private fun whileShowing(icon: Int, name: String, detail: String, control: String) = Feature(icon, name, detail) {
        host.sheet.tell(name, "While a screen is showing on this TV, press OK on the remote and choose “$control”.")
    }

    private val record get() = Feature(R.drawable.ic_record, "Record", "Save what a phone or computer shows", choices.recording.value) {
        val sheet = host.sheet.options("Record a screen", "While a screen is showing, press OK on the remote and choose “Record”.")
        sheet.add(Sheet.Option("Quality", choices.recording.value, R.drawable.ic_settings)) { choices.recording.ask(host) }
        sheet.add(Sheet.Option("Recordings", "${Recordings.list().size} saved", R.drawable.ic_movie)) { host.open(Section.RECORDINGS) }
    }
    private val secondTv get() = Feature(R.drawable.ic_copy, "Second TV", "Show the same picture in another room") {
        host.sheet.tell("Send to a second TV", "Open AirCast on the other TV first. Then, while a screen is showing here, press OK on the remote and choose “Second TV”.")
    }
    private val screens get() = pick(R.drawable.ic_screens, "Screens at once", "Several devices side by side", choices.screens)
    private val games get() = switch(R.drawable.ic_bolt, "Game mode", "The shortest delay. Needs good Wi-Fi", prefs.delayMs <= GAME_DELAY) { prefs.delayMs = if (it) GAME_DELAY else 100 }
    private val picture get() = pick(R.drawable.ic_tv, "Picture quality", "For iPhone, iPad and Mac, up to 4K", choices.resolution)
    private val access get() = pick(R.drawable.ic_lock, "Who can connect", "Ask, use a PIN, or allow all", choices.access)
    private val recent: Feature
        get() {
            val entries = app.history.entries()
            return Feature(R.drawable.ic_history, "Recent", entries.firstOrNull()?.let { "${it.name}, ${ago(it.at)}" } ?: "Devices that shared here", entries.size.takeIf { it > 0 }?.toString()) {
                if (entries.isEmpty()) { host.sheet.tell("Recent", "Devices that share their screen here will be listed."); return@Feature }
                val sheet = host.sheet.options("Recent")
                entries.take(12).forEach { sheet.add(Sheet.Option(it.name, "${it.what} · ${ago(it.at)}", R.drawable.ic_phone)) {} }
                sheet.add(Sheet.Option("Clear this list", icon = R.drawable.ic_trash)) { app.history.clear(); host.refresh() }
            }
        }

    fun all(): List<Pair<String, List<Feature>>> = listOf(
        "While a screen is showing" to listOf(record, secondTv, screens,
            whileShowing(R.drawable.ic_rotate, "Rotate", "Turn a sideways picture upright", "Rotate"),
            switch(R.drawable.ic_zoom, "Fill the screen", "No black bars; the edges are cut off", prefs.fill) { prefs.fill = it },
            whileShowing(R.drawable.ic_mute, "Mute", "Silence one screen, keep the others", "Mute"),
            whileShowing(R.drawable.ic_swap, "Switch screens", "Choose which one has the sound", "Switch"),
            switch(R.drawable.ic_wifi, "Connection speed", "Shown when a screen appears", prefs.showSpeed) { prefs.showSpeed = it }),
        "Picture and sound" to listOf(picture, games, pick(R.drawable.ic_history, "Delay", "Raise it if something stutters", choices.delay),
            switch(R.drawable.ic_image, "HEVC", "Needed for 4K from Apple devices", prefs.hevc, restart = true) { prefs.hevc = it }),
        "Connecting" to listOf(access,
            Feature(R.drawable.ic_check, "Remembered devices", "These connect without asking", app.access.devices().size.toString()) { forgetDevices(host) },
            switch(R.drawable.ic_phone, "AirPlay", "iPhone, iPad and Mac", prefs.airPlay, restart = true) { prefs.airPlay = it },
            switch(R.drawable.ic_laptop, "App and browsers", "Android, Windows and Chromebook", prefs.webCast, restart = true) { prefs.webCast = it },
            switch(R.drawable.ic_server, "DLNA", "Media apps such as VLC", prefs.dlna, restart = true) { prefs.dlna = it }, recent),
        "Play" to listOf(
            Feature(R.drawable.ic_record, "Recordings", "Play, copy or delete them", Recordings.list().size.toString()) { host.open(Section.RECORDINGS) },
            Feature(R.drawable.ic_movie, "Videos", "On this device") { host.open(Section.MEDIA, "videos") },
            Feature(R.drawable.ic_music, "Music", "On this device") { host.open(Section.MEDIA, "music") },
            Feature(R.drawable.ic_image, "Photos", "On this device") { host.open(Section.MEDIA, "photos") },
            Feature(R.drawable.ic_captions, "Subtitles", "Add your own files", Subtitles.list().size.toString()) { host.open(Section.MEDIA, "subtitles") },
            Feature(R.drawable.ic_server, "Media servers", "Plex, Jellyfin, a network drive") { host.open(Section.MEDIA) }),
        "Always ready" to listOfNotNull(
            if (BuildConfig.FLAVOR != "tv") null else switch(R.drawable.ic_power, "Start with the TV", "Ready as soon as it is on", prefs.startOnBoot) { prefs.startOnBoot = it },
            switch(R.drawable.ic_tv, "In the background", "Receive while other apps are open", prefs.background) { prefs.background = it },
            switch(R.drawable.ic_music, "Keep music playing", "When you leave the player", prefs.keepPlaying) { prefs.keepPlaying = it },
            Feature(R.drawable.ic_update, "Updates", if (Updater.installs) "Installed from inside the app" else "Opens the download page", (Updater.state as? Updater.Available)?.release?.version ?: BuildConfig.VERSION_NAME) {
                host.open(Section.SETTINGS, "Updates and about")
            }),
    )

    companion object {
        private const val GAME_DELAY = 40

        fun ago(t: Long): String {
            val m = (System.currentTimeMillis() - t) / 60_000
            return when { m < 1 -> "just now"; m < 60 -> "$m min ago"; m < 1440 -> "${m / 60} h ago"; else -> "${m / 1440} d ago" }
        }
    }
}

/** Lists the devices that may connect without asking, to forget one or all. */
fun forgetDevices(host: MainActivity) {
    val access = App.instance.access
    val known = access.devices()
    if (known.isEmpty()) { host.sheet.tell("Remembered devices", "None yet. Devices you allow are listed here."); return }
    val sheet = host.sheet.options("Remembered devices", "Choose one to forget it. It has to ask again next time.")
    known.forEach { d -> sheet.add(Sheet.Option(d.name, icon = R.drawable.ic_phone)) { access.forget(d.id); host.refresh() } }
    sheet.add(Sheet.Option("Forget all", icon = R.drawable.ic_trash)) { access.forgetAll(); host.refresh() }
}

/** All features as tiles, by what they are for. */
class FeaturesPage(host: MainActivity) : ColumnPage(host) {
    private val features = Features(host)

    override fun build(): LinearLayout = ui.column(heading("Features", "Everything AirCast can do. Gold means it is on."), gap = 10).apply {
        features.all().forEach { (name, group) -> addView(ui.section(name)); addView(ui.features(group, across = 3), Ui.wide()) }
    }
}
