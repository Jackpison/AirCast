package com.aircast.desktop

import com.aircast.core.MediaItemInfo
import com.aircast.core.MediaKind
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** The videos, music and photos in this user's own folders, and AirCast's recordings. */
enum class Library(val title: String, private val folders: List<String>, private val xdg: String, private val types: Set<String>, val kind: MediaKind) {
    VIDEOS("Videos", listOf("Videos", "Movies"), "VIDEOS", setOf("mp4", "m4v", "mkv", "mov", "webm", "avi", "ts", "mpg", "mpeg", "wmv", "flv", "3gp"), MediaKind.VIDEO),
    MUSIC("Music", listOf("Music"), "MUSIC", setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma"), MediaKind.AUDIO),
    PHOTOS("Photos", listOf("Pictures"), "PICTURES", setOf("jpg", "jpeg", "png", "gif", "bmp"), MediaKind.IMAGE);

    val folder: File get() {
        val home = System.getProperty("user.home")
        return named(home) ?: folders.map { File(home, it) }.let { all -> all.firstOrNull { it.isDirectory } ?: all.first() }
    }

    /** On Linux these folders can have other names, which are listed in a file. */
    private fun named(home: String): File? = if (Computer.kind != Computer.Kind.LINUX) null else runCatching {
        File(System.getenv("XDG_CONFIG_HOME") ?: "$home/.config", "user-dirs.dirs").readLines()
            .firstNotNullOfOrNull { Regex("XDG_${xdg}_DIR=\"(.*)\"").matchEntire(it.trim())?.groupValues?.get(1) }
            ?.replace("\$HOME", home)?.let(::File)?.takeIf { it.isDirectory && it.path.trimEnd('/') != home }
    }.getOrNull()

    /** The newest first. */
    fun files() = list(folder, types)

    companion object {
        val recordings: File get() = File(VIDEOS.folder, "AirCast")
        fun recorded() = list(recordings, setOf("mp4"))

        /** Windows itself does not hide names that start with a dot. */
        private fun hidden(f: File) = f.isHidden || f.name.startsWith(".")

        /** Follows no links, so a link back to a parent folder cannot send it round in circles. */
        fun list(folder: File, types: Set<String>): List<File> = folder.walkTopDown().maxDepth(6)
            .onEnter { it == folder || (!hidden(it) && !java.nio.file.Files.isSymbolicLink(it.toPath())) }
            .filter { it.isFile && !hidden(it) && it.extension.lowercase() in types }.take(5000)
            .map { it to it.lastModified() }.sortedByDescending { it.second }.map { it.first }.toList()

        fun item(f: File) = MediaItemInfo(f.path, title = f.nameWithoutExtension, kind = entries.firstOrNull { f.extension.lowercase() in it.types }?.kind ?: MediaKind.VIDEO)

        /** A name for a new recording that every system accepts. */
        fun newRecording(from: String): File {
            val who = from.map { if (it.isLetterOrDigit() || it in " -_'") it else ' ' }.joinToString("").trim().take(40).ifEmpty { "Screen" }
            return File(recordings.apply { mkdirs() }, "$who ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss"))}.mp4")
        }
    }
}
