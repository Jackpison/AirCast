package com.aircast.app.media

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.aircast.app.App
import com.aircast.app.ui.PlayerActivity
import com.aircast.core.MediaControl
import com.aircast.core.MediaItemInfo
import com.aircast.core.MediaKind
import java.io.File

/**
 * Plays files and streams: from DLNA apps, AirPlay video, and the media browser.
 * ExoPlayer lives on the main thread, so other threads read a copy of its state.
 */
@OptIn(UnstableApi::class)
class MediaPlayer(private val context: Context) : MediaControl {
    /** Whoever started the current item. [onEnded] returns true if it will play something else next. */
    class Owner(val onEnded: () -> Boolean = { false }, val onClosedOnTv: () -> Unit = {})

    var onChanged: (() -> Unit)? = null
    private var owner = Owner()

    var player: ExoPlayer? = null; private set
    @Volatile var item: MediaItemInfo? = null; private set
    @Volatile var error: String? = null; private set
    @Volatile override var state = MediaControl.State.EMPTY; private set
    @Volatile override var positionMs = 0L; private set
    @Volatile override var durationMs = 0L; private set
    @Volatile var bufferedMs = 0L; private set
    @Volatile var finished = false; private set
    @Volatile private var volumeNow = 100
    @Volatile private var mutedNow = false
    private var request = 0

    val isActive get() = item != null && state != MediaControl.State.STOPPED && state != MediaControl.State.EMPTY

    override var volume: Int
        get() = volumeNow
        set(v) { volumeNow = v; applyVolume() }
    override var muted: Boolean
        get() = mutedNow
        set(v) { mutedNow = v; applyVolume() }

    private fun applyVolume() = App.ui { player?.volume = if (mutedNow) 0f else (volumeNow / 100f).let { it * it } }

    private val tick = object : Runnable {
        override fun run() { copyState(); App.later(250, this) }
    }

    private fun copyState() {
        val p = player ?: return
        positionMs = p.currentPosition.coerceAtLeast(0)
        bufferedMs = p.bufferedPosition.coerceAtLeast(0)
        durationMs = if (p.duration == C.TIME_UNSET) item?.durationMs ?: 0 else p.duration
    }

    override fun load(item: MediaItemInfo) = play(item)

    fun play(item: MediaItemInfo, startMs: Long = 0, from: String? = null, owner: Owner = Owner()) = App.ui {
        Hub.beforeMedia()
        request++
        this.owner = owner
        this.item = item
        error = null
        finished = false
        positionMs = startMs
        durationMs = item.durationMs
        state = MediaControl.State.LOADING
        if (from != null) App.instance.history.add(from, item.title.ifEmpty { "Media" })
        if (item.kind == MediaKind.IMAGE) {
            releasePlayer()
            state = MediaControl.State.PLAYING
        } else {
            val p = player ?: create().also { player = it }
            p.setMediaItem(mediaItem(item, Subtitles.matching(item)), startMs)
            p.prepare()
            p.play()
            App.cancel(tick); App.later(250, tick)
        }
        App.instance.show(PlayerActivity::class.java)
        notifyChanged()
    }

    private fun mediaItem(item: MediaItemInfo, subtitle: File?) = MediaItem.Builder()
        .setUri(item.url)
        .setMimeType(when (item.mime?.lowercase()) {
            "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl" -> MimeTypes.APPLICATION_M3U8
            else -> if (item.url.substringBefore('?').endsWith(".m3u8", true)) MimeTypes.APPLICATION_M3U8 else null
        })
        .setMediaMetadata(MediaMetadata.Builder().setTitle(item.title).setArtist(item.artist)
            .setArtworkUri(item.artUrl?.let(Uri::parse)).build())
        .setSubtitleConfigurations(listOfNotNull(subtitle?.let {
            MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(it)).setMimeType(Subtitles.mime(it))
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).setLabel(it.nameWithoutExtension).build()
        })).build()

    /** Restarts the current item with a different subtitle file, at the same place. */
    fun setSubtitle(file: File?) { item?.let { i -> player?.let { it.setMediaItem(mediaItem(i, file), it.currentPosition); it.prepare() } } }

    private fun create(): ExoPlayer {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent("AirCast")
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        if (!App.instance.prefs.hardware) renderers.setMediaCodecSelector { mime, secure, tunneling ->
            MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling).sortedBy { it.hardwareAccelerated }
        }
        return ExoPlayer.Builder(context, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)))
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 1_000, 2_500).build())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().apply {
                volume = if (mutedNow) 0f else (volumeNow / 100f).let { it * it }
                addListener(object : Player.Listener {
                    override fun onEvents(p: Player, events: Player.Events) {
                        if (item == null) return
                        copyState()
                        val before = state
                        state = when {
                            p.playbackState == Player.STATE_ENDED || p.playerError != null -> MediaControl.State.STOPPED
                            p.playbackState == Player.STATE_IDLE -> state
                            !p.playWhenReady -> MediaControl.State.PAUSED
                            p.playbackState == Player.STATE_BUFFERING -> MediaControl.State.LOADING
                            else -> MediaControl.State.PLAYING
                        }
                        if (state != before || events.containsAny(Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_VIDEO_SIZE_CHANGED)) notifyChanged()
                        if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && p.playbackState == Player.STATE_ENDED) ended()
                    }

                    override fun onPlayerError(e: PlaybackException) {
                        error = when {
                            e.errorCode in 2000..2999 -> "The media could not be loaded. The device that sent it may have gone to sleep."
                            e.errorCode in 4000..4999 -> "This device cannot decode that format."
                            else -> "That media could not be played."
                        }
                        android.util.Log.w("AirCast", "Playback failed", e)
                    }
                })
            }
    }

    private fun ended() {
        val current = request
        App.ui {
            if (request != current || owner.onEnded()) return@ui
            finished = true
            close()
        }
    }

    override fun play() = App.ui { if (player?.playbackState == Player.STATE_ENDED) player?.seekTo(0); player?.play() }
    override fun pause() = App.ui { player?.pause() }
    override fun seekTo(ms: Long) = App.ui { player?.seekTo(ms); positionMs = ms }
    override fun stop() = App.ui { if (isActive) close() }
    fun stopIfActive() { if (isActive || item != null) close() }

    fun closeFromTv() { val by = owner; close(); by.onClosedOnTv() }

    private fun close() {
        request++
        releasePlayer()
        item = null
        positionMs = 0
        state = MediaControl.State.STOPPED
        notifyChanged()
    }

    private fun releasePlayer() {
        App.cancel(tick)
        player?.release()
        player = null
    }

    private fun notifyChanged() { onChanged?.invoke(); Hub.changed() }
}
