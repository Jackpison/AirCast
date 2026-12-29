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

    interface Host { fun showPrompt(request: AccessControl.Request?, pin: String?) }

    fun ask(r: AccessControl.Request?) { request = r; update(r != null) }

    fun pin(p: String?) {
        App.cancel(hidePin)
        pin = p
        if (p != null) App.later(60_000, hidePin)
        update(p != null)
    }

    fun refresh() { (App.instance.visible as? Host)?.showPrompt(request, pin) }

    private fun update(needed: Boolean) {
        if (needed && App.instance.visible !is Host) App.instance.show(MainActivity::class.java)
        refresh()
    }
}
