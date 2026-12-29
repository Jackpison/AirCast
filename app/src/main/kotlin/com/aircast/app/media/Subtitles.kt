package com.aircast.app.media

import android.net.Uri
import androidx.media3.common.MimeTypes
import com.aircast.app.App
import com.aircast.core.MediaItemInfo
import java.io.File

/** Subtitle files, sent from the web page and matched to videos by name. */
object Subtitles {
    val folder: File get() = File(App.instance.filesDir, "subtitles").apply { mkdirs() }
    private val types = mapOf("srt" to MimeTypes.APPLICATION_SUBRIP, "vtt" to MimeTypes.TEXT_VTT, "ass" to MimeTypes.TEXT_SSA, "ssa" to MimeTypes.TEXT_SSA)

    fun list(): List<File> = folder.listFiles { f -> f.extension.lowercase() in types }.orEmpty().sortedBy { it.name.lowercase() }
    fun mime(f: File) = types.getValue(f.extension.lowercase())

    fun matching(item: MediaItemInfo): File? {
        fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val names = listOf(item.title, item.title.substringBeforeLast('.'), Uri.decode(item.url.substringBefore('?').substringAfterLast('/')).substringBeforeLast('.'))
            .map(::plain).filter { it.length > 2 }
        return list().firstOrNull { f -> plain(f.nameWithoutExtension).let { s -> names.any { it == s || s.startsWith(it) } } }
    }

    /** Stores an upload, or returns why it was refused. The name comes from the network. */
    fun save(name: String, data: ByteArray): String? {
        val clean = name.substringAfterLast('/').substringAfterLast('\\').filter { it >= ' ' && it !in "<>:\"|?*" }.trim().trimStart('.').takeLast(120)
        if (clean.substringAfterLast('.', "").lowercase() !in types) return "Only .srt, .vtt, .ass and .ssa files are supported"
        if (list().size >= 200) return "The subtitle folder is full"
        File(folder, clean).writeBytes(data)
        return null
    }
}
