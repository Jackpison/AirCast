package com.aircast.app

import android.app.Activity
import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.aircast.app.ui.MainActivity
import com.aircast.core.AccessControl
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

class App : Application() {
    lateinit var prefs: Prefs private set
    lateinit var access: AccessControl private set
    lateinit var history: History private set

    /** The AirCast screen that is showing right now, if any. */
    var visible: Activity? = null
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        access = AccessControl(prefs.accessStore)
        history = History(this)
        applyProxy()
        access.onAsk = { request -> ui { Prompts.ask(request) } }
        access.onPin = { pin -> ui { Prompts.pin(pin) } }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { visible = a; Prompts.refresh() }
            override fun onActivityPaused(a: Activity) { if (visible === a) visible = null }
            override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityStopped(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
    }

    /** Brings up a screen. From the background, Android 10+ allows that only with the overlay permission. */
    fun show(activity: Class<out Activity>) {
        val intent = Intent(this, activity).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        runCatching { (visible ?: this).startActivity(intent) }.onFailure { Log.w("AirCast", "Could not open ${activity.simpleName}", it) }
        if (!canOpenFromBackground) ReceiverService.notifyWaiting(this, intent)
    }

    val canOpenFromBackground: Boolean
        get() = visible != null || Build.VERSION.SDK_INT < 29 || Settings.canDrawOverlays(this)

    /** Internet media goes through the proxy; devices at home never do. */
    fun applyProxy() {
        val parts = prefs.proxy.split(':')
        val port = parts.getOrNull(1)?.toIntOrNull()
        val proxy = if (parts.size == 2 && port in 1..65535) Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(parts[0], port!!)) else null
        ProxySelector.setDefault(if (proxy == null) systemProxy else object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = listOf(if (isHome(uri.host)) Proxy.NO_PROXY else proxy)
            override fun connectFailed(uri: URI, address: SocketAddress, e: java.io.IOException) = Unit
        })
    }

    private val systemProxy: ProxySelector? = ProxySelector.getDefault()

    private fun isHome(host: String?): Boolean {
        val h = host ?: return true
        val b = h.split('.').map { it.toIntOrNull() ?: return h == "localhost" || h.endsWith(".local") || ':' in h }
        return b.size == 4 && (b[0] == 10 || b[0] == 127 || (b[0] == 192 && b[1] == 168) || (b[0] == 172 && b[1] in 16..31) || (b[0] == 169 && b[1] == 254))
    }

    companion object {
        lateinit var instance: App private set
        private val main = Handler(Looper.getMainLooper())

        fun ui(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block) }
        fun later(ms: Long, block: Runnable) = main.postDelayed(block, ms)
        fun cancel(block: Runnable) = main.removeCallbacks(block)
        fun background(block: () -> Unit) = Thread {
            try { block() } catch (e: Exception) { Log.w("AirCast", "Background work failed", e) }
        }.apply { isDaemon = true; start() }

        val isTv: Boolean by lazy {
            val c: Context = instance
            (c.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
                c.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) || c.packageManager.hasSystemFeature("amazon.hardware.fire_tv")
        }
    }
}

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
