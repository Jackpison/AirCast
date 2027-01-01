package com.aircast.app

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import com.aircast.app.airplay.AirPlayReceiver
import com.aircast.app.media.AudioOutput
import com.aircast.app.media.Hub
import com.aircast.app.media.MediaPlayer
import com.aircast.app.media.MirrorSession
import com.aircast.app.ui.MainActivity
import com.aircast.core.AccessMode
import com.aircast.core.Cast
import com.aircast.core.CastReceiver
import com.aircast.core.CastSink
import com.aircast.core.DlnaRenderer
import com.aircast.core.HttpServer
import com.aircast.core.MediaControl
import com.aircast.core.MediaItemInfo
import com.aircast.core.Ssdp
import com.aircast.core.SsdpResponder
import com.aircast.core.WebPages
import java.net.InetAddress

/** Keeps every receiver running and follows the network as it comes, goes and changes. */
class ReceiverService : Service() {
    private lateinit var app: App
    private val thread = HandlerThread("AirCast-service")
    private lateinit var work: Handler
    private var airPlay: AirPlayReceiver? = null
    private var dlna: DlnaRenderer? = null
    private var ssdp: SsdpResponder? = null
    private var http: HttpServer? = null
    private var https: HttpServer? = null
    private var multicast: WifiManager.MulticastLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var address: InetAddress? = null
    private var network: Network? = null
    private var stopping = false

    private val hubListener = object : Hub.Listener {
        override fun onHubChanged() {
            val lock = wifi ?: return
            if (App.isTv) return // it holds the lock all the time
            if (Hub.isIdle) { if (lock.isHeld) lock.release() } else if (!lock.isHeld) lock.acquire()
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(n: Network, p: LinkProperties) = check(500)
        override fun onLost(n: Network) = check(1500)
        private fun check(delay: Long) { work.removeCallbacks(recheck); work.postDelayed(recheck, delay) }
    }
    /** The same address over a new connection counts too: whatever listened on the old one may be cut off. */
    private val recheck = Runnable { if (!stopping && Networks.find(this).let { it?.address != address || it?.network != network }) restart() }

    override fun onCreate() {
        super.onCreate()
        app = App.instance
        running = this
        foreground()
        thread.start()
        work = Handler(thread.looper)
        val manager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicast = manager.createMulticastLock("aircast").apply { setReferenceCounted(false); acquire() }
        // A phone saves its battery while nothing plays. A TV has none, and some could not be reached any more once their
        // radio went back to saving power after a screen had ended. The other mode would also end with every change of app.
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29 && !App.isTv) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifi = manager.createWifiLock(mode, "aircast").apply { setReferenceCounted(false); if (App.isTv) acquire() }
        Hub.listen(hubListener)
        Networks.connectivity(this).registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), networkCallback)
        work.post { startAll() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (intent?.action == ACTION_RESTART) work.post { restart() }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(intent: Intent?) { if (!app.prefs.background) stopSelf() }

    override fun onDestroy() {
        stopping = true
        running = null
        Hub.unlisten(hubListener)
        runCatching { Networks.connectivity(this).unregisterNetworkCallback(networkCallback) }
        work.post {
            stopAll()
            multicast?.release()
            wifi?.let { if (it.isHeld) it.release() }
            thread.quitSafely()
        }
        super.onDestroy()
    }

    private fun restart() { stopAll(); startAll(); if (!stopping) foreground() } // the name may be new

    private fun startAll() {
        if (stopping) return
        val prefs = app.prefs
        val home = Networks.find(this)
        val local = home?.address
        address = local
        network = home?.network
        problems = emptyList()
        if (local == null) { publish(); return }
        val failed = ArrayList<String>()
        fun part(name: String, start: () -> Unit) = try { start() } catch (e: Exception) { Log.e(TAG, "$name failed to start", e); failed += name }

        val receiver = CastReceiver(app.access, { app.prefs.fps }, ::openCast)
        val web = WebPages({ prefs.name }, SharedFiles, prefs.uuid)
        val identity = prefs.identity()
        if (prefs.webCast) part("Browser sharing") {
            https = HttpServer(Cast.PORT, identity.serverContext(), "AirCast-https",
                onWebSocket = { r, ws -> if (r.path == Cast.PATH) receiver.serve(ws) }) { web.secure(it) }
        }
        if (prefs.dlna) dlna = DlnaRenderer(prefs.announcedName("DLNA"), prefs.uuid, DlnaMedia { dlna?.playNext() == true }) { from, ask ->
            // An address can move to another device, so it is trusted for some hours only.
            val ip = from.hostAddress.orEmpty()
            val id = "ip:$ip"
            app.access.mode == AccessMode.OPEN || app.access.isKnown(id) ||
                (ask && app.access.ask(id, "A DLNA app at $ip", "DLNA", 25_000, source = ip, guest = true))
        }.also { renderer ->
            Hub.media.onChanged = renderer::changed
        }
        part("Local web page") {
            http = HttpServer(8080, name = "AirCast-http") { r ->
                dlna?.handle(r) ?: web.plain(r, https?.port)
            }
        }
        part("Discovery") {
            val targets = LinkedHashMap<String, SsdpResponder.Target>()
            val base = "http://${local.hostAddress}:${http?.port}"
            dlna?.types?.forEach { targets[it] = SsdpResponder.Target("$base/dlna/device.xml") }
            https?.let {
                targets[Ssdp.AIRCAST_TYPE] = SsdpResponder.Target("https://${local.hostAddress}:${it.port}/", mapOf(
                    "X-AirCast-Name" to android.net.Uri.encode(prefs.name), "X-AirCast-Id" to prefs.uuid))
            }
            ssdp = SsdpResponder(local, prefs.uuid, targets)
        }
        if (prefs.airPlay) part("AirPlay") { startAirPlay() }
        problems = failed
        webAddress = http?.let { "${local.hostAddress}:${it.port}" }
        secureAddress = https?.let { "https://${local.hostAddress}:${it.port}" }
        publish()
    }

    private fun startAirPlay() {
        val a = AirPlayReceiver(app, address ?: return)
        if (a.start()) { airPlay = a; return }
        // Just after the TV starts, the network may not carry announcements yet.
        work.postDelayed(retryAirPlay, 4000)
        throw IllegalStateException("AirPlay did not start")
    }

    private val retryAirPlay = Runnable {
        if (stopping || airPlay != null) return@Runnable
        runCatching { startAirPlay() }.onSuccess { problems = problems - "AirPlay"; publish() }
    }

    private fun stopAll() {
        work.removeCallbacks(retryAirPlay)
        app.access.cancel() // or a waiting question would hold up the shutdown
        airPlay?.stop(); airPlay = null
        ssdp?.close(); ssdp = null
        Hub.media.onChanged = null
        dlna?.close(); dlna = null
        https?.close(); https = null
        http?.close(); http = null
        webAddress = null; secureAddress = null
        App.ui { Hub.mirrors.toList().forEach { it.end() } }
    }

    fun stopMusic() { airPlay?.stopMusicFromTv() }

    private fun openCast(from: com.aircast.core.CastSession): CastSink? {
        val via = when (from.kind) { "browser" -> "Browser"; "android" -> "Android"; else -> "AirCast TV" }
        val session: MirrorSession = Hub.open(from.name, via, from::requestKeyFrame) {
            App.background { from.end("Stopped on the TV") }
        } ?: return null
        return object : CastSink {
            override fun onVideoFormat(format: Cast.VideoFormat) = session.videoFormat(format)
            override fun onAudioFormat(format: Cast.AudioFormat) = session.audioFormat(AudioOutput.Coding.PCM, format.rate, format.channels)
            override fun onVideo(ptsUs: Long, key: Boolean, data: ByteArray) = session.video(ptsUs, key, data)
            override fun onAudio(ptsUs: Long, pcm: ByteArray) = session.sound(ptsUs, pcm)
            override fun onEnd() = session.finished()
        }
    }

    private fun publish() = App.ui { onStateChanged?.invoke() }

    private fun foreground() {
        val notification = Notices.builder(this, Notices.QUIET).setContentTitle("AirCast is ready").setContentText("Visible as ${app.prefs.name}")
            .setSmallIcon(R.drawable.ic_stat).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(1, notification)
    }

    companion object {
        private const val TAG = "AirCast"
        private const val ACTION_RESTART = "restart"

        var running: ReceiverService? = null; private set
        var onStateChanged: (() -> Unit)? = null

        /** For typing into a browser, such as 192.168.1.20:8080. */
        @Volatile var webAddress: String? = null; private set
        @Volatile var secureAddress: String? = null; private set
        @Volatile var problems: List<String> = emptyList(); private set

        fun start(c: Context) {
            val i = Intent(c, ReceiverService::class.java)
            runCatching { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }
                .onFailure { Log.w(TAG, "Receiver could not start", it) }
        }

        fun stop(c: Context) { c.stopService(Intent(c, ReceiverService::class.java)) }

        /** Applies changed settings. */
        fun restart(c: Context) { if (running != null) c.startService(Intent(c, ReceiverService::class.java).setAction(ACTION_RESTART)) }
    }
}

/** Media started by a DLNA app: when it ends, the app's next item follows. */
private class DlnaMedia(private val next: () -> Boolean) : MediaControl by Hub.media {
    override fun load(item: MediaItemInfo) = Hub.media.play(item, 0, from = "DLNA", owner = MediaPlayer.Owner(onEnded = next))
}
