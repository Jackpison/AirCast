package com.aircast.core

import java.net.URL

enum class MediaKind { VIDEO, AUDIO, IMAGE }

/** One playable thing: a DLNA item, a URL sent over AirPlay, or a file on this device. */
data class MediaItemInfo(
    val url: String,
    val title: String = "",
    val kind: MediaKind = MediaKind.VIDEO,
    val mime: String? = null,
    val artist: String = "",
    val artUrl: String? = null,
    val durationMs: Long = 0,
) {
    companion object {
        private val IMAGE = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp")
        private val AUDIO = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma")

        fun kindOf(mime: String?, upnpClass: String?, url: String): MediaKind {
            val hint = (mime ?: "") + " " + (upnpClass ?: "")
            val ext = url.substringBefore('?').substringAfterLast('.', "").lowercase()
            return when {
                "image/" in hint || "imageItem" in hint -> MediaKind.IMAGE
                "audio/" in hint || "audioItem" in hint -> MediaKind.AUDIO
                "video/" in hint || "videoItem" in hint -> MediaKind.VIDEO
                ext in IMAGE -> MediaKind.IMAGE
                ext in AUDIO -> MediaKind.AUDIO
                else -> MediaKind.VIDEO
            }
        }
    }
}

/** What the DLNA renderer drives. Methods may be called on any thread. */
interface MediaControl {
    enum class State { EMPTY, LOADING, PLAYING, PAUSED, STOPPED }

    val state: State
    val positionMs: Long
    val durationMs: Long
    var volume: Int // 0..100
    var muted: Boolean

    fun load(item: MediaItemInfo)
    fun play()
    fun pause()
    fun stop()
    fun seekTo(ms: Long)
}

/** Links from other devices may only point at the web, never at this app's own files. */
fun isWebLink(url: String) = url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

internal fun formatTime(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return "%d:%02d:%02d".format(java.util.Locale.US, s / 3600, s / 60 % 60, s % 60)
}

internal fun parseTime(text: String): Long? {
    val parts = text.trim().split(':')
    if (parts.size != 3) return null
    val h = parts[0].toLongOrNull() ?: return null
    val m = parts[1].toLongOrNull() ?: return null
    val s = parts[2].toDoubleOrNull() ?: return null
    return ((h * 3600 + m * 60) * 1000 + s * 1000).toLong()
}
