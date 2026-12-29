package com.aircast.core

import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class QrTest {
    /** A camera's picture of a code: brightness, then the colours that nobody needs. */
    private fun photo(text: String, light: Int = 230, dark: Int = 25, noise: Int = 0, turned: Boolean = false, inverted: Boolean = false): ByteArray {
        val code = Qr.squares(text)
        val random = Random(4)
        val picture = ByteArray(W * H * 3 / 2) { 90 }
        val size = 12
        val left = (W - code.size * size) / 2; val top = (H - code.size * size) / 2
        for (y in 0 until code.size * size) for (x in 0 until code.size * size) {
            val on = (if (turned) code[code.size - 1 - x / size][y / size] else code[y / size][x / size]) != inverted
            picture[(top + y) * W + left + x] = ((if (on) dark else light) + if (noise > 0) random.nextInt(2 * noise) - noise else 0).coerceIn(0, 255).toByte()
        }
        return picture
    }

    @Test fun `reads its own codes`() {
        val text = "http://192.168.1.20:8080/"
        assertEquals(text, Qr.read(photo(text), W, H))
        assertEquals("noisy and dim", text, Qr.read(photo(text, light = 150, dark = 60, noise = 12), W, H))
        assertEquals("on its side", text, Qr.read(photo(text, turned = true), W, H))
        assertEquals("light on dark", text, Qr.read(photo(text, inverted = true), W, H))
    }

    @Test fun `finds nothing in a picture without a code`() {
        assertNull(Qr.read(ByteArray(W * H * 3 / 2), W, H))
        assertNull(Qr.read(ByteArray(W * H * 3 / 2).also { Random(1).nextBytes(it) }, W, H))
    }

    private companion object { const val W = 1280; const val H = 720 }
}
