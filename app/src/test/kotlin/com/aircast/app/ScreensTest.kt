package com.aircast.app

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.aircast.app.media.Hub
import com.aircast.app.ui.MainActivity
import com.aircast.core.AccessControl
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.net.InetAddress

/** Opens every screen, walks it with a remote, and can save pictures of it. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class Screens(private val tv: Boolean) {
    protected val app get() = RuntimeEnvironment.getApplication() as App
    protected lateinit var activity: Activity

    @Before fun network() {
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadow = shadowOf(connectivity)
        shadow.clearAllNetworks()
        val network = ShadowNetwork.newInstance(7)
        shadow.addNetwork(network, null)
        val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        shadow.setNetworkCapabilities(network, caps)
        val address = ReflectionHelpers.callConstructor(LinkAddress::class.java,
            ClassParameter.from(InetAddress::class.java, InetAddress.getByName("192.168.1.20")), ClassParameter.from(Int::class.java, 24))
        val link = LinkProperties()
        ReflectionHelpers.callInstanceMethod<Any>(link, "addLinkAddress", ClassParameter.from(LinkAddress::class.java, address))
        shadow.setLinkProperties(network, link)
        val wifi = (app.getSystemService(Context.WIFI_SERVICE) as WifiManager)
        val info = org.robolectric.shadows.ShadowWifiInfo.newInstance()
        shadowOf(info).setFrequency(5180); shadowOf(info).setLinkSpeed(433)
        shadowOf(wifi).setConnectionInfo(info)
        val h264 = android.media.MediaFormat.createVideoFormat("video/avc", 1920, 1080)
        org.robolectric.shadows.ShadowMediaCodecList.reset()
        org.robolectric.shadows.ShadowMediaCodecList.addCodec(org.robolectric.shadows.MediaCodecInfoBuilder.newBuilder().setName("c2.test.avc.decoder")
            .setIsHardwareAccelerated(true).setIsSoftwareOnly(false).setCapabilities(org.robolectric.shadows.MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder()
                .setMediaFormat(h264).setColorFormats(intArrayOf(android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)).setProfileLevels(arrayOf(android.media.MediaCodecInfo.CodecProfileLevel().apply {
                    profile = android.media.MediaCodecInfo.CodecProfileLevel.AVCProfileHigh; level = android.media.MediaCodecInfo.CodecProfileLevel.AVCLevel52
                })).build()).build())
        // A TV has a remote and no touch screen; views take focus differently then.
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(!tv)
        app.prefs.name = "Living room"
    }

    /** Pretends that the receivers run; the real ones have their own tests. */
    protected fun receiving() {
        ReflectionHelpers.setStaticField(ReceiverService::class.java, "running", Robolectric.buildService(ReceiverService::class.java).get())
        ReflectionHelpers.setStaticField(ReceiverService::class.java, "webAddress", "192.168.1.20:8080")
        ReflectionHelpers.setStaticField(ReceiverService::class.java, "secureAddress", "https://192.168.1.20:8443")
    }

    protected fun open() {
        assertEquals(tv, App.isTv)
        activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        settle()
    }

    protected fun settle() = repeat(3) { shadowOf(Looper.getMainLooper()).idle() }

    protected fun texts(v: View = activity.window.decorView): List<String> =
        if (v.visibility != View.VISIBLE) emptyList() else if (v is TextView) listOf(v.text.toString())
        else if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()

    protected fun tap(label: String) {
        fun find(v: View): View? = if (v is TextView && v.text.toString() == label) v
            else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        var v: View? = find(activity.window.decorView) ?: throw AssertionError("“$label” is not on screen: ${texts()}")
        while (v != null && !v.isClickable) v = v.parent as? View
        v!!.performClick()
        settle()
    }

    protected fun press(code: Int) {
        val used = activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        // Moving the focus is the window's job, and there is no real window here.
        val direction = mapOf(KeyEvent.KEYCODE_DPAD_LEFT to View.FOCUS_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to View.FOCUS_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP to View.FOCUS_UP, KeyEvent.KEYCODE_DPAD_DOWN to View.FOCUS_DOWN)[code]
        if (!used && direction != null) activity.window.decorView.findFocus()?.focusSearch(direction)?.requestFocus(direction)
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        settle()
    }

    protected fun shot(name: String) {
        val folder = System.getProperty("screenshots").orEmpty().ifEmpty { return }
        val v = activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun assertShows(text: String) = assertTrue("“$text” in ${texts()}", texts().any { text in it })
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvScreensTest : Screens(true) {
    @Test fun home() {
        app.history.add("Priya's iPhone", "Screen mirroring, AirPlay")
        receiving(); open()
        for (t in listOf("Living room", "Ready", "192.168.1.20:8080", "5 GHz, 433 Mbps", "Priya's iPhone")) assertShows(t)
        assertNotNull("the remote has a starting point", activity.window.decorView.findFocus())
        shot("tv-home")
    }

    @Test fun `a long name stays on one line`() {
        app.prefs.name = "Fire TV in the bedroom"; receiving(); open()
        fun name(v: View): TextView? = if (v is TextView && v.text.toString() == app.prefs.name) v else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { name(g.getChildAt(it)) } }
        assertEquals(1, name(activity.window.decorView)!!.lineCount)
        shot("tv-long-name")
    }

    @Test fun `every section opens and Back returns home`() {
        receiving(); open()
        for ((section, expected) in listOf("Media" to "Recordings", "Settings" to "Who can connect", "Help" to "What are you sharing from?")) {
            tap(section); assertShows(expected)
            assertNotNull(activity.window.decorView.findFocus())
            shot("tv-${section.lowercase()}")
            press(KeyEvent.KEYCODE_BACK)
            assertShows("Pick this name")
        }
    }

    @Test fun `help has a guide for each device`() {
        receiving(); open(); tap("Help")
        for (g in listOf("iPhone or iPad", "Mac", "Android phone", "Windows, Chromebook or Linux", "Opening by itself on Fire TV", "Something is not working")) {
            tap(g); assertShows("1"); shot("tv-help-${g.take(6).trim()}")
            press(KeyEvent.KEYCODE_BACK); assertShows("What are you sharing from?")
        }
    }

    @Test fun `settings switch and keep the remote's place`() {
        receiving(); open(); tap("Settings"); tap("Ways to connect")
        press(KeyEvent.KEYCODE_DPAD_DOWN); press(KeyEvent.KEYCODE_DPAD_DOWN)
        val row = focused()
        assertTrue(row, row.startsWith("DLNA") && row.endsWith("On"))
        activity.window.decorView.findFocus().performClick(); settle()
        assertFalse(app.prefs.dlna)
        assertEquals("the remote stays on the same row", row.removeSuffix("On") + "Off", focused())
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("left leads back to the group", texts(activity.window.decorView.findFocus()).contains("Ways to connect"))
        assertShows("DLNA")
    }

    @Test fun `every settings group opens`() {
        receiving(); open(); tap("Settings")
        for ((group, row) in listOf("This device" to "Name", "Who can connect" to "New devices", "Picture" to "iPhone and Mac resolution", "Recording" to "Recording quality",
            "Running" to "Start with the device", "Updates and about" to "Check for updates")) { tap(group); assertShows(row); shot("tv-settings-${group.take(7).trim()}") }
    }

    @Test fun `a sheet keeps the remote to itself`() {
        receiving(); open(); tap("Settings"); tap("Picture")
        activity.window.decorView.findFocus().performClick(); settle(); Thread.sleep(250); settle()
        assertShows("The best this TV and network can do")
        assertTrue("starts on the current choice", texts(activity.window.decorView.findFocus()).contains("Automatic"))
        shot("tv-sheet")
        repeat(12) { press(KeyEvent.KEYCODE_DPAD_LEFT); press(KeyEvent.KEYCODE_DPAD_UP) }
        assertTrue(texts(activity.window.decorView.findFocus()).contains("Automatic"))
        press(KeyEvent.KEYCODE_BACK)
        assertFalse(texts().any { "The best this TV" in it })
        assertTrue(focused().contains("iPhone and Mac resolution"))
        activity.window.decorView.findFocus().performClick(); settle(); tap("4K")
        assertEquals(2160, app.prefs.resolution)
    }

    @Test fun `an update is offered on the home screen`() {
        receiving(); open()
        ReflectionHelpers.setField(Updater, "state", Updater.Available(com.aircast.core.Release("0.2.0", "https://github.com/x", 1, null, "Faster start.")))
        Updater.onChanged!!(); settle()
        assertShows("AirCast 0.2.0 is ready"); shot("tv-update")
        tap("Settings"); tap("Updates and about"); assertShows("Faster start."); shot("tv-about")
        ReflectionHelpers.setField(Updater, "state", Updater.Idle)
    }

    private fun focused() = activity.window.decorView.findFocus().let { it.contentDescription?.toString() ?: texts(it).joinToString() }

    @Test fun `music shows its cover and progress`() {
        val cover = java.io.ByteArrayOutputStream().also { o -> Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2F6F8F.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 80, o) }.toByteArray()
        val view = com.aircast.app.ui.MusicView(com.aircast.app.ui.Ui(Robolectric.buildActivity(MainActivity::class.java).setup().get().also { activity = it }))
        activity.setContentView(view)
        val n = Hub.NowPlaying("Phone").apply { track = com.aircast.core.TrackInfo("A Song", "An Artist", "An Album"); this.cover = cover; durationMs = 200_000; positionMs = 50_000; positionAt = System.nanoTime() / 1_000_000 }
        view.show(n); settle()
        assertShows("An Artist · An Album"); assertShows("/ 3:20"); shot("tv-music")
    }

    @Test fun `asks before a new device connects`() {
        receiving(); open()
        var answer: Boolean? = null
        val waiting = Thread { answer = app.access.ask("test-device-0001", "Sam's phone", "AirPlay", 10_000) }.apply { start() }
        Thread.sleep(300); settle()
        assertShows("Sam's phone wants to connect")
        shot("tv-ask")
        tap("Allow")
        waiting.join(3000); settle()
        assertEquals(true, answer)
        assertFalse(texts().any { "wants to connect" in it })
        assertTrue(app.access.isKnown("test-device-0001"))
    }

    @Test fun `player shows two screens and its controls`() {
        fun send(name: String) = Hub.open(name, "Browser", {}, {})!!.also { it.videoFormat(com.aircast.core.Cast.VideoFormat("h264", 1280, 720)) }
        val first = send("Laptop"); val second = send("Sam's phone")
        settle()
        activity = Robolectric.buildActivity(com.aircast.app.ui.PlayerActivity::class.java).setup().get()
        Thread.sleep(200); settle()
        assertTrue("only the newest screen has sound", first.muted && !second.muted)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertShows("Switch to Laptop"); assertShows("Sam's phone\n")
        shot("tv-player")
        activity.window.decorView.findFocus().performClick(); settle()
        assertTrue("sound follows the choice", !first.muted && second.muted)
        press(KeyEvent.KEYCODE_BACK) // closes the controls
        assertFalse(activity.isFinishing)
        press(KeyEvent.KEYCODE_BACK); assertShows("Press Back again")
        press(KeyEvent.KEYCODE_BACK); settle()
        assertTrue(first.ended && second.ended && Hub.mirrors.isEmpty() && activity.isFinishing)
    }

    @Test fun `shows a PIN`() { receiving(); open(); Prompts.pin("4821"); settle(); assertShows("4 8 2 1"); shot("tv-pin"); Prompts.pin(null) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-port-xhdpi")
class PhoneScreensTest : Screens(false) {
    @Test fun `opens on sharing, and receives only when asked`() {
        open()
        assertShows("Share this phone")
        shot("phone-share")
        tap("Receive"); assertShows("Start receiving"); shot("phone-receive")
        tap("Settings"); assertShows("Who can connect"); shot("phone-settings")
        tap("Media"); assertShows("Recordings")
        tap("Help"); assertShows("What are you sharing from?")
    }
}
