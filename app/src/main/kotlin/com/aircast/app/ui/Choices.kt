package com.aircast.app.ui

import com.aircast.app.App
import com.aircast.app.ReceiverService
import com.aircast.app.media.PictureLimits
import com.aircast.app.media.SurfaceEncoder
import com.aircast.core.AccessMode

/** A setting with a few possible values, offered in Settings and on feature tiles alike. */
class Choice<T>(val name: String, val detail: String, private val options: List<T>, private val get: () -> T, private val label: (T) -> Sheet.Option,
    private val set: (T) -> Unit) {
    val value get() = label(get()).label

    fun ask(host: MainActivity) = host.sheet.choose(name, options, get(), label) { set(it); host.refresh() }
}

class Choices(private val host: MainActivity) {
    private val prefs = App.instance.prefs

    /** Settings that other devices notice need the receivers to start again. */
    private fun apply(change: () -> Unit) { change(); ReceiverService.restart(host) }

    val access = Choice("New devices", "Choose PIN if people you don't know use this network", listOf(AccessMode.ASK, AccessMode.PIN, AccessMode.OPEN), { prefs.accessMode }, {
        when (it) {
            AccessMode.ASK -> Sheet.Option("Ask me", "You approve each device once with the remote")
            AccessMode.PIN -> Sheet.Option("PIN", "Safest. Each device enters a PIN from the TV once")
            AccessMode.OPEN -> Sheet.Option("Allow all", "Anyone on this network can cast without asking")
        }
    }) { apply { prefs.accessMode = it } }

    val resolution = Choice("iPhone and Mac resolution", "Automatic uses 4K when the TV, its video chip and the network can do it", listOf(0, 720, 1080, 1440, 2160), { prefs.resolution }, {
        when (it) {
            0 -> Sheet.Option("Automatic", "The best this TV and network can do")
            2160 -> Sheet.Option("4K", "Newer iPhones, iPads and Macs; needs fast Wi-Fi")
            else -> Sheet.Option(PictureLimits.label(it))
        }
    }) { apply { prefs.resolution = it } }

    val delay = Choice("Delay", "Raise it if the picture or sound stutters, lower it for games", listOf(40, 70, 100, 150, 250, 400), { prefs.delayMs }, {
        Sheet.Option("$it ms", when (it) { 40 -> "For games"; 100 -> "Balanced"; 400 -> "For weak Wi-Fi"; else -> null })
    }) { prefs.delayMs = it }

    val screens = Choice("Screens at once", "How many devices can share side by side", listOf(1, 2, 3, 4), { prefs.maxScreens }, { Sheet.Option("$it") }) { prefs.maxScreens = it }

    val recording by lazy {
        Choice("Recording quality", "Higher makes larger files", listOf(480, 720, 1080, 2160).filter { it <= maxOf(1080, SurfaceEncoder.limit) }, { prefs.recordHeight },
            { Sheet.Option(PictureLimits.label(it)) }) { prefs.recordHeight = it }
    }
}
