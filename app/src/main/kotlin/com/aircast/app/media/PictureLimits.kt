package com.aircast.app.media

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.aircast.app.App
import com.aircast.app.Networks

/** How sharp a picture this device can show, given its video chip, its screen and its network. */
object PictureLimits {
    /** What the chip decodes at 60 fps, as a picture height; 0 without a hardware decoder. Slow the first time. */
    val chip: Int by lazy { maxOf(VideoDecoder.hardwareLimit("h264", 60.0), hevc) }
    private val hevc: Int by lazy { VideoDecoder.hardwareLimit("h265", 60.0) }

    /** The best mode of the connected screen. Apps draw in 1080p on most TVs, but video can use all of it. */
    fun screen(c: Context): Int {
        val display = (c.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(Display.DEFAULT_DISPLAY) ?: return 1080
        return display.supportedModes.maxOfOrNull { minOf(it.physicalWidth, it.physicalHeight) } ?: 1080
    }

    /** Picture height to offer Apple devices. They send anything above 1080p as HEVC only. */
    fun airPlayHeight(c: Context): Int {
        val prefs = App.instance.prefs
        if (prefs.resolution > 0) return if (prefs.hevc) prefs.resolution else minOf(prefs.resolution, 1080)
        val fast = (Networks.find(c)?.megabits ?: 0) >= FAST_LINK
        return if (prefs.hevc && prefs.hardware && fast && hevc >= 2160 && screen(c) >= 2160) 2160 else 1080
    }

    fun label(height: Int) = if (height >= 2160) "4K" else "${height}p"

    private const val FAST_LINK = 200 // Mbps; real throughput is about half
}
