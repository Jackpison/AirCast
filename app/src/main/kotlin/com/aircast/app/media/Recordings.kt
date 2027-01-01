package com.aircast.app.media

import com.aircast.app.App
import java.io.File

object Recordings {
    val folder: File get() = File(App.instance.filesDir, "recordings").apply { mkdirs() }

    fun list(): List<File> = folder.listFiles { f -> f.extension == "mp4" }.orEmpty().sortedByDescending { it.lastModified() }

    fun count() = folder.list { _, name -> name.endsWith(".mp4") }?.size ?: 0

    fun newFile(from: String): File {
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date())
        return File(folder, "$time ${from.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(30)}".trim() + ".mp4")
    }

    /** Copies a private recording to the public Movies folder. Blocks. */
    fun export(file: File) {
        val app = App.instance
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Movies/AirCast")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = app.contentResolver
            val uri = resolver.insert(android.provider.MediaStore.Video.Media.getContentUri("external_primary"), values)
                ?: throw java.io.IOException("No public storage")
            try {
                resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES), "AirCast")
            dir.mkdirs()
            val copy = File(dir, file.name)
            file.copyTo(copy, overwrite = true)
            android.media.MediaScannerConnection.scanFile(app, arrayOf(copy.path), arrayOf("video/mp4"), null)
        }
    }
}
