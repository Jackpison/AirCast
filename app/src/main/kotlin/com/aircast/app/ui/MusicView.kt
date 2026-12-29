package com.aircast.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.aircast.app.R
import com.aircast.app.media.Hub

/** The song that is playing, on a background in the colour of its cover. */
class MusicView(private val ui: Ui) : FrameLayout(ui.c) {
    private val cover = ImageView(ui.c).apply { background = ui.box(ui.raised, 20); clipToOutline = true; scaleType = ImageView.ScaleType.CENTER_CROP; setImageResource(R.drawable.ic_music) }
    private val title = ui.display("", 40f, lines = 2)
    private val artist = ui.text("", 21f, ui.muted, lines = 2)
    private val bar = ui.Progress()
    private val time = ui.text("", 15f, ui.muted)
    private var coverShown: ByteArray? = null

    init {
        setBackgroundColor(ui.ground)
        val words = ui.column(title, artist, gap = 10)
        words.addView(bar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(4)).apply { topMargin = ui.dp(20) })
        words.addView(time)
        val side = ui.dp(if (ui.compact) 240 else 320)
        addView(LinearLayout(ui.c).apply {
            orientation = if (ui.compact) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(ui.dp(48), ui.dp(27), ui.dp(48), ui.dp(27))
            addView(cover, LinearLayout.LayoutParams(side, side).apply { if (ui.compact) bottomMargin = ui.dp(28) else marginEnd = ui.dp(48) })
            addView(words, LinearLayout.LayoutParams(ui.dp(if (ui.compact) 280 else 420), WRAP_CONTENT))
        }, Ui.fill())
    }

    fun show(n: Hub.NowPlaying) {
        title.text = n.track.title.ifEmpty { "Playing from ${n.from}" }
        artist.text = listOf(n.track.artist, n.track.album).filter { it.isNotEmpty() }.joinToString(" · ")
        if (n.cover !== coverShown) {
            coverShown = n.cover
            val b = n.cover?.let(::decode)
            if (b != null) cover.setImageBitmap(b) else cover.setImageResource(R.drawable.ic_music)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(b?.let(::shade) ?: ui.ground, ui.ground))
        }
        tick(n)
    }

    fun tick(n: Hub.NowPlaying) {
        val at = if (n.positionAt == 0L) 0 else (n.positionMs + System.nanoTime() / 1_000_000 - n.positionAt).coerceIn(0, n.durationMs)
        val known = n.durationMs > 0
        bar.visibility = if (known) VISIBLE else INVISIBLE
        bar.value = if (known) at.toFloat() / n.durationMs else 0f
        time.text = if (known) "${Ui.clock(at)} / ${Ui.clock(n.durationMs)}" else ""
    }

    /** Covers come from other devices: never decode one larger than it can be shown. */
    private fun decode(data: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, o)
        o.inSampleSize = 1
        while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > 1400) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        return BitmapFactory.decodeByteArray(data, 0, data.size, o)
    }

    private fun shade(b: Bitmap): Int {
        val c = Bitmap.createScaledBitmap(b, 1, 1, true).getPixel(0, 0)
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[2] = hsv[2].coerceAtMost(0.34f)
        return Color.HSVToColor(hsv)
    }
}
