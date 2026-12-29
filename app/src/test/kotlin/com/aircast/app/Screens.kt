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
import com.aircast.app.ui.MainActivity
import org.junit.Assert.*
import org.junit.Before
import org.robolectric.Robolectric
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
        app.prefs.intro = false
        // The home screen moves for as long as it is open, and the test's clock would run along forever.
        ReflectionHelpers.callStaticMethod<Any>(android.animation.ValueAnimator::class.java, "setDurationScale", ClassParameter.from(Float::class.java, 0f))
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
