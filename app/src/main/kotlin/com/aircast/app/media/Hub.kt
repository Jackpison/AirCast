package com.aircast.app.media

import com.aircast.app.App
import com.aircast.app.ui.PlayerActivity
import com.aircast.core.TrackInfo

/** Everything that is on screen or playing right now. Lists change on the main thread only. */
object Hub {
    interface Listener { fun onHubChanged() }

    /** Music sent over AirPlay without a picture. */
    class NowPlaying(val from: String) {
        var track = TrackInfo()
        var cover: ByteArray? = null
        var positionMs = 0L
        var positionAt = 0L
        var durationMs = 0L
    }

    private val listeners = LinkedHashSet<Listener>()
    val mirrors = ArrayList<MirrorSession>()
    val media: MediaPlayer by lazy { MediaPlayer(App.instance) }
    var nowPlaying: NowPlaying? = null
        private set

    val isIdle get() = mirrors.isEmpty() && nowPlaying == null && !media.isActive

    fun listen(l: Listener) { listeners += l }
    fun unlisten(l: Listener) { listeners -= l }
    fun changed() = App.ui { listeners.toList().forEach { it.onHubChanged() } }

    /** Reserves a place for a sender's screen; null when the TV is full. Any thread. */
    @Synchronized fun open(name: String, via: String, askKeyFrame: (() -> Unit)?, disconnect: () -> Unit): MirrorSession? {
        if (reserved >= App.instance.prefs.maxScreens) return null
        reserved++
        val s = MirrorSession(name, via, askKeyFrame, disconnect)
        App.ui {
            if (s.ended) return@ui
            media.stopIfActive()
            mirrors.forEach { it.setMuted(true) } // the newest screen has the sound
            mirrors += s
            App.instance.history.add(name, "Screen mirroring, $via")
            App.instance.show(PlayerActivity::class.java)
            changed()
        }
        return s
    }

    @Volatile private var reserved = 0

    internal fun remove(s: MirrorSession) {
        synchronized(this) { reserved-- }
        mirrors -= s
        if (mirrors.isNotEmpty() && mirrors.all { it.muted }) mirrors.last().setMuted(false)
        changed()
    }

    fun setNowPlaying(n: NowPlaying?) = App.ui {
        if (n != null && nowPlaying == null) {
            media.stopIfActive()
            App.instance.history.add(n.from, "Music, AirPlay")
            nowPlaying = n
            App.instance.show(PlayerActivity::class.java)
        }
        nowPlaying = n
        changed()
    }

    /** Media replaces mirrored screens. AirPlay is left alone: the same connection may be carrying the media. */
    fun beforeMedia() = mirrors.filter { it.via != "AirPlay" }.forEach { it.end() }
}
