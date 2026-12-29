package com.aircast.app.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import com.aircast.app.App
import com.aircast.app.Networks
import com.aircast.app.R
import com.aircast.app.media.PictureLimits
import com.aircast.app.media.SurfaceEncoder
import com.aircast.app.send.ScreenShareService
import com.aircast.app.send.ScreenShareService.Phase
import com.aircast.app.send.Tv

/** Shows this phone's screen on a TV that runs AirCast. */
class SharePage(host: MainActivity) : ColumnPage(host) {
    private val tvs = ArrayList<Tv>()
    private var searching = false
    private var chosen: Tv? = null
    private val share = ScreenShareService

    override fun build(): LinearLayout {
        if (share.phase == Phase.IDLE) return idle()
        val page = ui.column(brand(), gap = 12)
        when (share.phase) {
            Phase.PIN -> pin(page)
            else -> {
                val state = when (share.phase) { Phase.CONNECTING -> "Connecting"; Phase.WAITING -> "Waiting for the TV"; else -> "Sharing" }
                val text = when (share.phase) { Phase.WAITING -> "Choose Allow with the TV remote."; Phase.SHARING -> "Your screen is on the TV. You can use other apps now."; else -> "This takes a second or two." }
                page.addView(ui.banner(ui.column(ui.chip(state, if (share.phase == Phase.SHARING) ui.good else ui.accent), ui.display(share.tvName, 32f), ui.text(text, 16f, ui.soft), gap = 8).inBanner()), Ui.wide())
                page.addView(ui.button(if (share.phase == Phase.SHARING) "Stop sharing" else "Cancel", primary = true) { share.stop(host) }, Ui.wide())
            }
        }
        return page
    }

    private fun idle(): LinearLayout {
        val page = ui.column(brand(), ui.banner(ui.column(ui.display("Share this phone", 34f), ui.text("Your screen on the TV, live.", 17f, ui.soft), gap = 6).inBanner()), gap = 12)
        share.message?.let { page.addView(ui.text(it, 16f, ui.danger)) }
        val buttons = ui.row(gap = 12).apply {
            for (b in listOf(ui.button(if (searching) "Searching…" else "Search again") { search() }, ui.button("Enter address") { typeAddress() })) addView(b, Ui.share())
        }
        if (tvs.isEmpty()) page.addView(ui.card(ui.empty(R.drawable.ic_tv, if (searching) "Looking for your TV" else "No TV found yet",
            if (searching) "This takes a few seconds." else "Open AirCast on the TV or computer, on the same Wi-Fi as this phone.", alive = searching), gap = 0).apply { addView(buttons, Ui.wide()) }, Ui.wide())
        else {
            page.addView(ui.section("Choose where to show it"))
            page.addView(ui.group().apply { tvs.forEach { tv -> addView(ui.line(R.drawable.ic_tv, tv.name, tv.host) { connect(tv) }, Ui.wide()) } }, Ui.wide())
            page.addView(buttons, Ui.wide())
        }
        page.addView(ui.section("How it is sent"))
        val options = ui.group()
        if (Build.VERSION.SDK_INT >= 29) options.addView(ui.line(R.drawable.ic_volume, "Share sound", "Some music and film apps do not allow it", on = prefs.shareSound) {
            prefs.shareSound = !prefs.shareSound; refresh()
        }, Ui.wide())
        options.addView(ui.line(R.drawable.ic_image, "Picture quality", null, PictureLimits.label(prefs.shareQuality)) {
            host.sheet.choose("Picture quality", listOf(720, 1080, 1440, 2160).filter { it <= maxOf(1080, SurfaceEncoder.limit) }, prefs.shareQuality,
                { Sheet.Option(PictureLimits.label(it), if (it > 1080) "Needs fast Wi-Fi" else null) }) { prefs.shareQuality = it; refresh() }
        }, Ui.wide())
        page.addView(options, Ui.wide())
        return page
    }

    private fun pin(page: LinearLayout) {
        page.addView(ui.text("Enter the PIN shown on ${share.tvName}", 18f))
        share.message?.let { page.addView(ui.text(it, 15f, ui.danger)) }
        val field = EditText(host).apply { inputType = InputType.TYPE_CLASS_NUMBER; textSize = 34f; hint = "0000"; filters = arrayOf(android.text.InputFilter.LengthFilter(4)) }
        page.addView(field, Ui.wide())
        page.addView(ui.row(ui.button("Connect", primary = true) { share.enterPin(field.text.toString()) }, ui.button("Cancel") { share.stop(host) }, gap = 12))
        field.post { field.requestFocus() }
    }

    fun search() {
        if (searching || share.phase != Phase.IDLE) return
        searching = true
        tvs.clear()
        host.refresh()
        App.background {
            val lock = (app.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("aircast-search").apply { acquire() }
            val home = Networks.find(app)
            if (!App.isTv) Networks.prefer(app, home)
            try { Tv.search(home?.address) { tv -> App.ui { tvs += tv; host.refresh() } } }
            finally { lock.release(); App.ui { searching = false; host.refresh() } }
        }
    }

    /** What every address on this network starts with, so that only the last number is left to type. */
    private val network get() = Networks.find(app)?.address?.hostAddress?.substringBeforeLast('.')?.plus(".") ?: "192.168.1."

    private fun typeAddress() = host.sheet.ask("TV address", prefs.lastTv.ifEmpty { network }, Sheet.ADDRESS, "On the TV, open AirCast and look under Computer, for example ${network}20.", "Connect", 15) {
        val tv = Tv.typed(it)
        if (tv == null) app.say("That is not an address like 192.168.1.20") else connect(tv)
    }

    private fun connect(tv: Tv) {
        chosen = tv
        if (Build.VERSION.SDK_INT >= 29 && prefs.shareSound && host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            host.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), SOUND)
        } else askCapture()
    }

    /** Also after a no to sound: the picture is then shared silently. */
    fun askCapture() {
        val m = host.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION") host.startActivityForResult(m.createScreenCaptureIntent(), 1)
    }

    fun onCapture(result: Int, data: Intent?) {
        val tv = chosen ?: return
        if (result == Activity.RESULT_OK && data != null) share.start(host, data, tv)
    }

    companion object { const val SOUND = 2 }
}
