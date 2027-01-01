package com.aircast.app.ui

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import com.aircast.app.Prompts
import com.aircast.core.AccessControl

/** Base for AirCast's screens: shows access questions, PINs and sheets on top of whatever is there. */
abstract class PromptActivity : Activity(), Prompts.Host {
    lateinit var ui: Ui private set
    val sheet by lazy { Sheet(this) }
    protected lateinit var root: FrameLayout
    private var prompt: View? = null
    private var shown: AccessControl.Request? = null
    private var shownAt = 0L

    /** Panels that take over the remote, the topmost last. */
    private val overlays = ArrayList<View>()
    private var before: View? = null
    val isCovered get() = overlays.isNotEmpty()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        ui = Ui(this)
        root = FrameLayout(this).apply { clipChildren = false }
        setContentView(root)
    }

    override fun onDestroy() { super.onDestroy(); sheet.close() }

    fun addOverlay(v: View) {
        if (overlays.isEmpty()) before = root.findFocus()
        overlays += v
        LoopView.restNow()
        root.addView(v, Ui.fill())
        prompt?.takeIf { it !== v }?.bringToFront() // a question about access stays on top
        holdFocus()
    }

    fun removeOverlay(v: View) {
        overlays -= v
        holdFocus()
        if (overlays.isEmpty()) {
            val back = before?.takeIf { it.isAttachedToWindow }
            before = null
            back?.requestFocus()
            leave(v)
            onUncovered()
        } else leave(v)
    }

    /** Lets a panel fade away. It takes no more keys or taps meanwhile. */
    private fun leave(v: View) {
        if (isDestroyed || isFinishing || v !is Shade) { root.removeView(v); return }
        v.leaving = true
        v.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        ui.fade(v, false) { root.removeView(v) }
    }

    /** The dark layer behind a panel, which covers the whole screen. */
    class Shade(c: android.content.Context) : FrameLayout(c) {
        var leaving = false
        override fun dispatchTouchEvent(e: android.view.MotionEvent) = leaving || super.dispatchTouchEvent(e)
    }

    protected open fun onUncovered() = Unit

    /** The remote must not wander off to what lies behind a panel. */
    private fun holdFocus() {
        for (i in 0 until root.childCount) (root.getChildAt(i) as? ViewGroup)?.descendantFocusability =
            if (overlays.isEmpty() || root.getChildAt(i) === overlays.last()) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    override fun showPrompt(request: AccessControl.Request?, pin: String?) {
        prompt?.let { if (it in overlays) removeOverlay(it) else leave(it) }
        prompt = null
        val fresh = request !== shown || request == null
        if (request != null && request !== shown) shownAt = SystemClock.uptimeMillis()
        shown = request
        if (request == null && pin == null) return
        val panel = if (request != null) {
            val allow = ui.button("Allow", primary = true) { request.answer(true) }.guarded()
            val deny = ui.button("Not now") { request.answer(false) }.guarded()
            ui.column(
                ui.display("${request.name} wants to connect", 28f),
                ui.text("Through ${request.via}. AirCast remembers the devices you allow. You can remove them in Settings.", 16f, ui.muted),
                ui.row(allow, deny, gap = 14).apply { setPadding(0, ui.dp(10), 0, 0) }, gap = 12,
            ).also { allow.post { allow.requestFocus() } }
        } else ui.column(
            ui.text("Enter this PIN on your device", 18f, ui.muted),
            ui.display(pin!!, 72f).apply { letterSpacing = .16f; setPadding(ui.dp(12), 0, 0, 0) }.apply { contentDescription = "PIN $pin" }, gap = 8,
        ).apply { gravity = Gravity.CENTER_HORIZONTAL }
        panel.background = ui.surface(18)
        panel.elevation = ui.dp(24).toFloat()
        panel.setPadding(ui.dp(34), ui.dp(30), ui.dp(34), ui.dp(32))
        val shade = Shade(this).apply {
            setBackgroundColor(Color.argb(170, 0, 0, 0))
            if (request != null) { isClickable = true; isFocusable = false }
            addView(panel, FrameLayout.LayoutParams(if (request != null && !ui.compact) ui.dp(560) else WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)
                .apply { setMargins(ui.dp(20), 0, ui.dp(20), 0) })
        }
        prompt = shade
        if (fresh) shade.visibility = View.INVISIBLE
        if (request != null) addOverlay(shade) else root.addView(shade, Ui.fill())
        if (fresh) { ui.fade(shade, true); panel.scaleX = .96f; panel.scaleY = .96f; panel.animate().scaleX(1f).scaleY(1f).setDuration(200).start() }
    }

    /** Ignores taps while another app draws over the question, so nobody can be tricked into saying yes. */
    private fun View.guarded() = apply { filterTouchesWhenObscured = true }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // A press that was meant for what the question has just covered must not let somebody in.
        val pressed = if (e.downTime > 0) e.downTime else SystemClock.uptimeMillis()
        if (shown != null && pressed < shownAt + SETTLE_MS) return true
        if (e.keyCode == KeyEvent.KEYCODE_BACK) {
            val r = shown
            if (r != null || sheet.isOpen) {
                if (e.action == KeyEvent.ACTION_UP) if (r != null) r.answer(false) else sheet.close()
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private companion object { const val SETTLE_MS = 700L }
}
