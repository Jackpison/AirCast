package com.aircast.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.net.URL

object Pictures {
    private const val MAX_BYTES = 30_000_000

    /** Loads a photo no larger than a 4K screen, the right way up. Null if it is not a photo or far too big. */
    fun load(c: Context, url: String): Bitmap? {
        val input = if (url.startsWith("content:")) c.contentResolver.openInputStream(Uri.parse(url)) ?: return null
            else URL(url).openConnection().apply { connectTimeout = 5000; readTimeout = 15_000 }.getInputStream()
        val data = input.use {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = it.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > MAX_BYTES) return null }
            out.toByteArray()
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        o.inSampleSize = 1
        while (o.outWidth / o.inSampleSize > 3840 || o.outHeight / o.inSampleSize > 2160) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        val b = BitmapFactory.decodeByteArray(data, 0, data.size, o) ?: return null
        val turn = when (ExifInterface(data.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> return b }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn) }, true)
    }
}
