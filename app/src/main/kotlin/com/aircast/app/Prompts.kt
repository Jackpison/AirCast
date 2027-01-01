package com.aircast.app

import com.aircast.app.ui.MainActivity
import com.aircast.core.AccessControl

/** Questions that must reach the viewer whatever AirCast screen is open. */
object Prompts {
    var request: AccessControl.Request? = null
        private set
    var pin: String? = null
        private set
    private val hidePin = Runnable { pin(null) }

    /** As long as a device that asks for the PIN waits for it. */
    private const val PIN_MS = 120_000L

    interface Host { fun showPrompt(request: AccessControl.Request?, pin: String?) }

    fun ask(r: AccessControl.Request?) { request = r; update(r?.let { "${it.name} wants to connect" }) }

    fun pin(p: String?) {
        App.cancel(hidePin)
        pin = p
        if (p != null) App.later(PIN_MS, hidePin)
        update(p?.let { "A device needs the PIN that AirCast shows" })
    }

    fun refresh() { (App.instance.visible as? Host)?.showPrompt(request, pin) }

    private fun update(news: String?) {
        if (news != null && App.instance.visible !is Host) App.instance.show(MainActivity::class.java, news)
        refresh()
    }
}
