package com.aircast.core

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter

/** Draws and reads QR codes. */
object Qr {
    /** Which squares are dark, row by row, with the white border that readers need. */
    fun squares(text: String): Array<BooleanArray> {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
        return Array(m.height) { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
    }

    /** The text of a code in a camera picture, or null. [picture] starts with one byte of brightness per point, as cameras send it. */
    fun read(picture: ByteArray, width: Int, height: Int): String? {
        val light = PlanarYUVLuminanceSource(picture, width, height, 0, 0, width, height, false)
        // TVs glow in dark rooms, and some codes are light on dark.
        for (source in listOf(light, light.invert())) try {
            return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
        } catch (e: NotFoundException) { continue } catch (e: ReaderException) { continue }
        return null
    }
}
