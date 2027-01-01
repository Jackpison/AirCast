package com.aircast.app

import android.os.Build
import android.provider.Settings
import com.aircast.app.media.Hub
import com.aircast.app.media.PictureLimits
import com.aircast.core.Finder
import com.aircast.core.Report

/** Everything that helps to find a fault on a device that is not at hand. [Report] takes out what is private. */
object ProblemReport {
    val device get() = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"

    /** Reads the log and asks the video chip, so not on the main thread. */
    fun write(): String {
        val app = App.instance
        val p = app.prefs
        fun part(title: String, vararg lines: () -> String) = Report.Part(title, lines.map { line -> runCatching(line).getOrElse { e -> "could not tell: ${e.javaClass.simpleName}" } })
        val parts = listOf(
            part("AirCast",
                { "${BuildConfig.VERSION_NAME}, ${BuildConfig.FLAVOR} app" },
                { "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.joinToString()}" },
                { "shown as a ${if (App.isTv) "TV" else "phone"}" }),
            part("Network",
                { Networks.find(app)?.let { "${it.kind}, ${it.detail.ifEmpty { "no details" }}, ${it.address.hostAddress}" } ?: "not on a home network" },
                { "VPN: ${if (Networks.vpn(app)) "on" else "off"}" }),
            part("Receiving",
                { if (ReceiverService.running == null) "off" else "on, web page at ${ReceiverService.webAddress ?: "no address"}, secure page ${if (ReceiverService.secureAddress == null) "off" else "on"}" },
                { "not running: ${ReceiverService.problems.joinToString().ifEmpty { "nothing" }}" },
                { "now: ${Hub.mirrors.joinToString { it.via }.ifEmpty { "no screens" }}${if (Hub.media.isActive) ", media" else ""}${if (Hub.nowPlaying != null) ", music" else ""}" }),
            part("Sharing",
                { "last search: ${Finder.lastSearch.joinToString("; ")}" },
                { "used a TV before: ${p.lastTv.isNotEmpty()}; quality ${p.shareQuality}, sound ${p.shareSound}" }),
            part("Settings",
                { "AirPlay ${p.airPlay}, browsers and Android ${p.webCast}, DLNA ${p.dlna}, new devices ${p.accessMode}" },
                { "resolution ${p.resolution}, delay ${p.delayMs} ms, HEVC ${p.hevc}, hardware ${p.hardware}, screens ${p.maxScreens}" },
                { "background ${p.background}, start with the TV ${p.startOnBoot}, over other apps ${Settings.canDrawOverlays(app)}, proxy ${if (p.proxy.isEmpty()) "none" else "set"}" }),
            part("Picture",
                { "video chip up to ${PictureLimits.chip}, screen ${PictureLimits.screen(app)}, offered to Apple devices ${PictureLimits.airPlayHeight(app)}" }),
            Report.Part("Messages", messages()),
        )
        return Report.write(parts, listOf(p.name, p.lastTvName) + app.history.entries().map { it.name } + app.access.devices().map { it.name } + Hub.mirrors.map { it.name })
    }

    /** Android lets an app read its own messages, and nobody else's. */
    private fun messages(): List<String> = try {
        val log = ProcessBuilder("logcat", "-d", "-v", "time", "-t", "300").redirectErrorStream(true).start()
        val lines = log.inputStream.bufferedReader().use { it.readLines() }
        log.destroy()
        lines.filterNot { it.startsWith("---") }.takeLast(300).map { it.take(300) }
    } catch (e: java.io.IOException) { listOf("could not be read") }
}
