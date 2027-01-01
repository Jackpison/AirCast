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
import com.aircast.app.BuildConfig
import com.aircast.app.Networks
import com.aircast.app.R
import com.aircast.app.media.PictureLimits
import com.aircast.app.media.SurfaceEncoder
import com.aircast.app.send.ScreenShareService
import com.aircast.app.send.ScreenShareService.Phase
import com.aircast.app.send.ShareTile
import com.aircast.app.send.Tv
import com.aircast.core.Finder

/** Shows this phone's screen on a TV that runs AirCast. */
class SharePage(host: MainActivity) : ColumnPage(host) {
    private val tvs = ArrayList<Tv>()
    private var searching = false
    private var checking: String? = null
    private var alone = false // nothing but the router answered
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
        host.news()?.let { page.addView(it, Ui.wide()) }
        checking?.let { page.addView(ui.text("Looking for AirCast at $it…", 16f, ui.soft)) }
        val last = prefs.lastTvName.takeIf { prefs.lastTv.isNotEmpty() && it.isNotEmpty() && tvs.none { tv -> tv.id == prefs.lastTvId } }
        val buttons = ui.column(gap = 10).apply {
            if (canScan) addView(ui.button("Scan the code on the TV", primary = tvs.isEmpty() && last == null) { host.startActivityForResult(Intent(host, ScanActivity::class.java), SCAN) }, Ui.wide())
            addView(ui.row(gap = 12).apply {
                for (b in listOf(ui.button(if (searching) "Searching…" else "Search again") { search() }, ui.button("Enter address") { typeAddress() })) addView(b, Ui.share())
            }, Ui.wide())
        }
        if (last != null) {
            page.addView(ui.section("Last used"))
            page.addView(ui.group().apply { addView(ui.line(R.drawable.ic_history, last, "Connect again") { connectLast() }, Ui.wide()) }, Ui.wide())
        }
        if (tvs.isEmpty()) page.addView(ui.card(ui.empty(R.drawable.ic_tv, if (searching) "Looking for your TV" else "No TV found yet",
            if (searching) "This takes a few seconds." else reason(), alive = searching), gap = 0).apply { addView(buttons, Ui.wide()) }, Ui.wide())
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
        if (!App.isTv) options.addView(ui.line(R.drawable.ic_bolt, "Quick settings button", "Share to the last TV with one tap") {
            ShareTile.offer(app) { host.sheet.tell("Add the button", "Swipe down from the top of the screen twice, choose the pencil or Edit, and drag AirCast up to the other buttons.") }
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
            var answered = 0
            var count = 0
            try {
                // The TV may only just be starting, so it gets more than one chance.
                for (round in 1..3) {
                    answered = maxOf(answered, runCatching { Tv.search(home?.address) { tv -> count++; App.ui { tvs += tv; host.refresh() } } }.getOrDefault(0))
                    if (count > 0) break
                }
            } finally { lock.release(); App.ui { searching = false; alone = home != null && answered <= 1; host.refresh() } }
        }
    }

    private fun reason(): String {
        val home = Networks.find(app) ?: return "This phone is not on Wi-Fi. Connect it to the same Wi-Fi as the TV."
        val here = listOf(home.kind, home.detail.substringBefore(','), home.address.hostAddress).filter { !it.isNullOrEmpty() }.joinToString(" · ")
        return if (alone) "No device on this Wi-Fi answers this phone, so the router may be keeping them apart. Put the phone and the TV on the same Wi-Fi name, not a guest network, and switch off “AP isolation” in the router if it has it.\n\nThis phone: $here"
            else "Open AirCast on the TV or computer, on the same Wi-Fi as this phone.\n\nThis phone: $here"
    }

    /** What every address on this network starts with, so that only the last number is left to type. */
    private val network get() = Networks.find(app)?.address?.hostAddress?.substringBeforeLast('.')?.plus(".") ?: "192.168.1."

    private fun typeAddress() = host.sheet.ask("TV address", prefs.lastTv.ifEmpty { network }, Sheet.ADDRESS, "On the TV, open AirCast and look under Computer. Only the last number is yours to add.", "Connect", 21, ending = ":${Finder.WEB_PORT}") {
        val address = Tv.typed(it)
        if (address == null) app.say("That is not an address like ${network}20") else look(address)
    }

    /** Phones only: the TV app has neither the permission nor a camera. */
    private val canScan get() = BuildConfig.FLAVOR == "phone" && !App.isTv && app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    /** From the quick settings button, or the line of the last TV. */
    fun connectLast() {
        if (share.phase != Phase.IDLE) return
        if (prefs.lastTv.isEmpty()) { app.say("Choose a TV once. After that, one tap is enough."); return }
        checking = prefs.lastTvName.ifEmpty { prefs.lastTv }
        host.refresh()
        App.background {
            val home = Networks.find(app)
            if (!App.isTv) Networks.prefer(app, home)
            val tv = runCatching { Tv.last(home?.address) }.getOrNull()
            App.ui {
                val name = checking
                checking = null
                host.refresh()
                if (host.isDestroyed || share.phase != Phase.IDLE) return@ui
                if (tv != null) connect(tv) else host.sheet.tell("$name does not answer", "Switch the TV on and open AirCast there. Then try again.")
            }
        }
    }

    /** From a link on the TV's page. Anyone can make a link, so the phone's owner decides. */
    fun openLink(link: String) {
        val a = Tv.scanned(link)
        if (a == null || share.phase != Phase.IDLE) return
        look(a) { tv -> host.sheet.confirm("Share to ${tv.name}?", "This phone's screen will show on that device, at ${tv.host}. Android asks once more.", "Share") { connect(tv) } }
    }

    /** Before Android asks about the screen, so that nobody allows it for a TV that is not there. */
    private fun look(a: Tv.Address, found: (Tv) -> Unit = ::connect) {
        checking = a.host
        host.refresh()
        App.background {
            val home = Networks.find(app)
            if (!App.isTv) Networks.prefer(app, home)
            val place = runCatching { Tv.locate(a, home?.address) }.getOrDefault(Finder.Silent(false))
            App.ui {
                checking = null
                host.refresh()
                if (!host.isDestroyed && share.phase == Phase.IDLE) show(a.host, place, home != null, found)
            }
        }
    }

    internal fun show(address: String, place: Finder.Place, wifi: Boolean, found: (Tv) -> Unit) = when (place) {
        is Finder.Here -> found(Tv.of(place.receiver))
        is Finder.Elsewhere -> host.sheet.options("No answer from $address", "These do answer. The TV may have a new address.").let { list ->
            place.receivers.map(Tv::of).forEach { tv -> list.add(Sheet.Option(tv.name, tv.host, R.drawable.ic_tv)) { found(tv) } }
        }
        Finder.NotOpen -> host.sheet.tell("AirCast is not open there", "$address answers, but AirCast does not. Open AirCast on the TV, compare the address, and check that “Android and browsers” is on in Settings › Connections.")
        is Finder.Silent -> host.sheet.tell("No answer from $address", when {
            !wifi -> "This phone is not on Wi-Fi. Connect it to the same Wi-Fi as the TV."
            place.others -> "Other devices on this Wi-Fi answer, but the TV does not. Open AirCast on the TV and compare the address. If it is right, choose Help › Something is not working › Make this TV visible again there, or switch the TV's Wi-Fi off and on."
            else -> "No device on this Wi-Fi answers this phone. Use the same Wi-Fi name for both, not a guest network, and switch off “AP isolation” in the router if it has it."
        })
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
        @Suppress("DEPRECATION") host.startActivityForResult(m.createScreenCaptureIntent(), CAPTURE)
    }

    fun onResult(request: Int, result: Int, data: Intent?) {
        if (request == SCAN) { data?.getStringExtra(ScanActivity.ADDRESS)?.let(Tv::scanned)?.let(::look); return }
        val tv = chosen ?: return
        if (result == Activity.RESULT_OK && data != null) share.start(host, data, tv)
    }

    companion object { const val SOUND = 2; private const val CAPTURE = 1; private const val SCAN = 3 }
}
