package com.aircast.app.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import com.aircast.app.Prompts
import com.aircast.core.AccessControl

/** Base for AirCast's screens: shows access questions and PINs on top of whatever is there. */
abstract class PromptActivity : Activity(), Prompts.Host {
    protected lateinit var ui: Ui
    protected lateinit var root: FrameLayout
    private var prompt: View? = null
    private var shown: AccessControl.Request? = null
    private var before: View? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = Ui(this)
        root = FrameLayout(this).apply { clipChildren = false }
        setContentView(root)
    }

    override fun showPrompt(request: AccessControl.Request?, pin: String?) {
        prompt?.let { root.removeView(it) }
        prompt = null
        shown = request
        if (request == null && pin == null) { before?.requestFocus(); before = null; return }
        if (before == null) before = root.findFocus()
        val panel = if (request != null) {
            val allow = ui.button("Allow", primary = true) { request.answer(true) }
            val deny = ui.button("Not now") { request.answer(false) }
            ui.column(
                ui.text("${request.name} wants to connect", 26f, weight = 700),
                ui.text("Through ${request.via}. AirCast remembers devices you allow; you can remove them in Settings.", 16f, ui.muted),
                ui.row(allow, deny, gap = 14).apply { setPadding(0, ui.dp(10), 0, 0) }, gap = 12,
            ).also { allow.post { allow.requestFocus() } }
        } else ui.column(
            ui.text("Enter this PIN on your device", 18f, ui.muted),
            ui.text(pin!!.toList().joinToString(" "), 64f, weight = 700).apply { contentDescription = "PIN $pin" }, gap = 4,
        )
        panel.background = ui.box(ui.raisedHigh, 22)
        panel.setPadding(ui.dp(34), ui.dp(28), ui.dp(34), ui.dp(30))
        val shade = FrameLayout(this).apply {
            if (request != null) { setBackgroundColor(Color.argb(170, 0, 0, 0)); isClickable = true }
            addView(panel, FrameLayout.LayoutParams(if (request != null && !ui.compact) ui.dp(560) else WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)
                .apply { setMargins(ui.dp(20), 0, ui.dp(20), 0) })
        }
        prompt = shade
        root.addView(shade, Ui.fill())
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val r = shown
        if (r != null && e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP) r.answer(false)
            return true
        }
        return super.dispatchKeyEvent(e)
    }
}
