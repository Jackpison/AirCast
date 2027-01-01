package com.aircast.app.ui

import android.graphics.Color
import android.text.InputFilter
import android.text.InputType
import android.text.method.DigitsKeyListener
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.aircast.app.R

/** Choices, questions and text entry: a panel at the side on a TV, at the bottom on a phone. */
class Sheet(private val host: PromptActivity) {
    private val ui get() = host.ui
    private var shade: View? = null
    private var onDismiss: (() -> Unit)? = null
    val isOpen get() = shade != null

    class Option(val label: String, val detail: String? = null, val icon: Int? = null)

    /** A list that may still grow, such as TVs being found. */
    inner class Options(private val heading: android.widget.TextView, private val list: LinearLayout, private val shade: View) {
        val isOpen get() = this@Sheet.shade === shade
        fun title(t: String) { heading.text = t }
        fun add(o: Option, first: Boolean = false, pick: () -> Unit) {
            val v = ui.line(o.icon, o.label, o.detail, more = false) { close(); pick() }
            list.addView(v, Ui.wide())
            if (first || list.childCount == 1) v.post { v.requestFocus() }
        }
    }

    fun options(title: String, detail: String? = null): Options {
        val heading = ui.display(title, 24f)
        val list = ui.column(gap = 4)
        val body = ui.column(heading, gap = 12)
        if (detail != null) body.addView(ui.text(detail, 15f, ui.muted))
        body.addView(list, Ui.wide())
        return Options(heading, list, open(body))
    }

    fun <T> choose(title: String, options: List<T>, current: T, label: (T) -> Option, set: (T) -> Unit) {
        val sheet = options(title)
        val selected = options.indexOf(current)
        options.forEachIndexed { i, o ->
            val l = label(o)
            sheet.add(Option(l.label, l.detail, if (i == selected) R.drawable.ic_check else R.drawable.ic_blank), first = i == selected) { set(o) }
        }
    }

    /** Something to know, with nothing to decide. */
    fun tell(title: String, detail: String) {
        val done = ui.button("OK", primary = true) { close() }
        open(ui.column(ui.display(title, 24f), ui.text(detail, 17f, ui.muted), ui.row(done).apply { setPadding(0, ui.dp(8), 0, 0) }, gap = 12))
        done.post { done.requestFocus() }
    }

    fun news(title: String, points: List<String>, more: () -> Unit) {
        val done = ui.button("OK", primary = true) { close() }
        val body = ui.column(ui.display(title, 24f), gap = 14)
        // More would push the heading off the screen. All of it is a button away.
        val shown = if (points.size <= 8) points else points.take(6) + "And ${points.size - 6} more"
        shown.forEach { p -> body.addView(LinearLayout(host).apply {
            addView(ui.text("•", 16f, ui.accent), LinearLayout.LayoutParams(ui.dp(20), WRAP_CONTENT))
            addView(ui.text(p, 16f, ui.soft), Ui.share())
        }, Ui.wide()) }
        body.addView(ui.row(done, ui.button("All changes") { close(); more() }, gap = 12).apply { setPadding(0, ui.dp(8), 0, 0) })
        open(body)
        done.post { done.requestFocus() }
    }

    fun confirm(title: String, detail: String?, yes: String, no: String = "Cancel", action: () -> Unit) {
        val go = ui.button(yes, primary = true) { close(); action() }
        val stay = ui.button(no) { close() }
        val body = ui.column(ui.display(title, 24f), gap = 12)
        if (detail != null) body.addView(ui.text(detail, 16f, ui.muted))
        body.addView(ui.row(go, stay, gap = 12).apply { setPadding(0, ui.dp(8), 0, 0) })
        open(body)
        go.post { go.requestFocus() }
    }

    fun ask(title: String, value: String, type: Int, detail: String? = null, yes: String = "Save", maxLength: Int = 200, onCancel: () -> Unit = {}, ending: String? = null, done: (String) -> Unit) {
        val field = EditText(host).apply {
            inputType = type; setSingleLine(); textSize = if (type == InputType.TYPE_CLASS_NUMBER) 32f else if (type == ADDRESS) 26f else 20f
            if (type == ADDRESS) { keyListener = DigitsKeyListener.getInstance("0123456789.:"); setRawInputType(ADDRESS) } // the number pad with a dot; a colon can be pasted
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf(InputFilter.LengthFilter(maxLength))
            setText(value); setSelection(text.length)
        }
        val submit = { onDismiss = null; close(); done(field.text.toString().trim()) }
        field.setOnEditorActionListener { _, _, _ -> submit(); true }
        val body = ui.column(ui.display(title, 24f), gap = 12)
        if (detail != null) body.addView(ui.text(detail, 15f, ui.muted))
        if (ending == null) body.addView(field, Ui.wide()) else {
            // Many number pads have no colon, so the end is already there. It goes when somebody pastes another one.
            val rest = ui.text(ending, 26f, ui.muted)
            field.minWidth = ui.dp(120)
            field.setPadding(field.paddingLeft, field.paddingTop, ui.dp(2), field.paddingBottom)
            field.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable) { rest.visibility = if (':' in s) View.GONE else View.VISIBLE }
            })
            body.addView(LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL; addView(field, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)); addView(rest, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)) }, Ui.wide())
        }
        body.addView(ui.row(ui.button(yes, primary = true) { submit() }, ui.button("Cancel") { close() }, gap = 12).apply { setPadding(0, ui.dp(6), 0, 0) })
        open(body)
        onDismiss = onCancel
        field.post { field.requestFocus() }
    }

    companion object { const val ADDRESS = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL }

    fun close() {
        val s = shade ?: return
        shade = null
        host.removeOverlay(s)
        onDismiss.also { onDismiss = null }?.invoke()
    }

    private fun open(body: LinearLayout): View {
        close()
        val side = !ui.compact
        body.setPadding(ui.dp(28), ui.dp(if (side) 40 else 26), ui.dp(28), ui.dp(30))
        val panel = Pane(host).apply {
            show(body)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(ui.raised)
                val r = ui.dp(24).toFloat()
                cornerRadii = if (side) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r) else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            isClickable = true
        }
        val s = PromptActivity.Shade(host).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setOnClickListener { close() }
            isFocusable = false
            addView(panel, if (side) FrameLayout.LayoutParams(ui.dp(400), MATCH_PARENT, Gravity.END) else FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        }
        panel.isFocusable = false
        shade = s
        host.addOverlay(s)
        s.alpha = 0f
        s.animate().alpha(1f).setDuration(140).start()
        if (side) panel.translationX = ui.dp(48).toFloat() else panel.translationY = ui.dp(48).toFloat()
        panel.animate().translationX(0f).translationY(0f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).withLayer().start()
        return s
    }
}
