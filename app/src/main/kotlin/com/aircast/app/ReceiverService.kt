package com.aircast.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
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
import com.aircast.app.media.MirrorSession
import com.aircast.app.ui.MainActivity
import com.aircast.core.Cast
import com.aircast.core.CastReceiver
import com.aircast.core.CastSink
import com.aircast.core.DlnaRenderer
import com.aircast.core.HttpServer
import com.aircast.core.Ssdp
import com.aircast.core.SsdpResponder
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** What the home screen shows about this device's connection. */
data class NetworkInfo(val address: InetAddress, val kind: String, val detail: String)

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
    private var stopping = false

    private val hubListener = object : Hub.Listener {
        override fun onHubChanged() {
            // Holding the radio awake only while something plays keeps the stick cool.
            val lock = wifi ?: return
            if (Hub.isIdle) { if (lock.isHeld) lock.release() } else if (!lock.isHeld) lock.acquire()
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(n: Network, p: LinkProperties) = check(500)
        override fun onLost(n: Network) = check(1500)
        private fun check(delay: Long) { work.removeCallbacks(recheck); work.postDelayed(recheck, delay) }
    }
    private val recheck = Runnable { if (!stopping && findNetwork(this)?.address != address) restart() }

    override fun onCreate() {
        super.onCreate()
        app = App.instance
        running = this
        foreground()
        thread.start()
        work = Handler(thread.looper)
        val manager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicast = manager.createMulticastLock("aircast").apply { setReferenceCounted(false); acquire() }
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifi = manager.createWifiLock(mode, "aircast").apply { setReferenceCounted(false) }
        Hub.listen(hubListener)
        connectivity(this).registerNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), networkCallback)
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
        runCatching { connectivity(this).unregisterNetworkCallback(networkCallback) }
        work.post {
            stopAll()
            multicast?.release()
            wifi?.let { if (it.isHeld) it.release() }
            thread.quitSafely()
        }
        super.onDestroy()
    }

    private fun restart() { stopAll(); startAll() }

    private fun startAll() {
        if (stopping) return
        val prefs = app.prefs
        val local = findNetwork(this)?.address
        address = local
        problems = emptyList()
        if (local == null) { publish(); return }
        val failed = ArrayList<String>()
        fun part(name: String, start: () -> Unit) = try { start() } catch (e: Exception) { Log.e(TAG, "$name failed to start", e); failed += name }

        val receiver = CastReceiver(app.access, ::openCast)
        val web = WebPages(app)
        val identity = prefs.identity()
        if (prefs.webCast) part("Browser sharing") {
            https = HttpServer(8443, identity.serverContext(), "AirCast-https",
                onWebSocket = { r, ws -> if (r.path == Cast.PATH) receiver.serve(ws) }) { web.secure(it) }
        }
        if (prefs.dlna) dlna = DlnaRenderer(prefs.announcedName("DLNA"), prefs.uuid, Hub.media) { from ->
            val ip = from.hostAddress.orEmpty()
            app.access.ask("ip:$ip", "A DLNA app at $ip", "DLNA", 25_000)
        }.also { renderer ->
            Hub.media.onChanged = renderer::changed
        }
        part("Local web page") {
            http = HttpServer(8080, name = "AirCast-http") { r ->
                dlna?.handle(r)?.also { if (r.path.endsWith("/control")) { Hub.media.onEnded = dlna!!::playNext; Hub.media.onClosedHere = null } }
                    ?: web.plain(r, https?.port)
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
        if (prefs.airPlay) part("AirPlay") {
            val a = AirPlayReceiver(app)
            if (!a.start()) throw IllegalStateException("AirPlay did not start")
            airPlay = a
        }
        problems = failed
        webAddress = http?.let { "${local.hostAddress}:${it.port}" }
        secureAddress = https?.let { "https://${local.hostAddress}:${it.port}" }
        publish()
    }

    private fun stopAll() {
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
        val notification = builder(this, CHANNEL).setContentTitle("AirCast is ready").setContentText("Visible as ${app.prefs.name}")
            .setSmallIcon(R.drawable.ic_stat).setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(1, notification)
    }

    companion object {
        private const val TAG = "AirCast"
        private const val CHANNEL = "receiver"
        private const val CHANNEL_ALERT = "incoming"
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

        fun builder(c: Context, channel: String): Notification.Builder {
            if (Build.VERSION.SDK_INT < 26) @Suppress("DEPRECATION") return Notification.Builder(c)
            val manager = c.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Receiver", NotificationManager.IMPORTANCE_MIN))
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ALERT, "Incoming screens", NotificationManager.IMPORTANCE_HIGH))
            return Notification.Builder(c, channel)
        }

        /** Used when Android will not let us open the player over another app. */
        fun notifyWaiting(c: Context, open: Intent) {
            val n = builder(c, CHANNEL_ALERT).setContentTitle("Someone is casting to this device").setContentText("Open AirCast to watch")
                .setSmallIcon(R.drawable.ic_stat).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_IMMUTABLE)).build()
            runCatching { c.getSystemService(NotificationManager::class.java).notify(2, n) }
        }

        private fun connectivity(c: Context) = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        /** The home network: Wi-Fi, a cable, or this phone's own hotspot. */
        fun findNetwork(c: Context): NetworkInfo? {
            val manager = connectivity(c)
            for ((transport, kind) in listOf(NetworkCapabilities.TRANSPORT_ETHERNET to "Cable", NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi")) {
                @Suppress("DEPRECATION")
                for (n in manager.allNetworks) {
                    val caps = manager.getNetworkCapabilities(n) ?: continue
                    if (!caps.hasTransport(transport) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    val ip = manager.getLinkProperties(n)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address && !it.isLinkLocalAddress } ?: continue
                    return NetworkInfo(ip, kind, if (transport == NetworkCapabilities.TRANSPORT_WIFI) wifiDetail(c) else "")
                }
            }
            return runCatching {
                NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
                    .filterNot { n -> listOf("rmnet", "ccmni", "dummy", "tun", "pdp").any { n.name.startsWith(it) } }
                    .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                    ?.let { NetworkInfo(it, "Network", "") }
            }.getOrNull()
        }

        @Suppress("DEPRECATION")
        private fun wifiDetail(c: Context): String {
            val i = (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo ?: return ""
            val band = when (i.frequency) { in 2400..2500 -> "2.4 GHz"; in 4900..5900 -> "5 GHz"; in 5925..7200 -> "6 GHz"; else -> return "" }
            return if (i.linkSpeed > 0) "$band, ${i.linkSpeed} Mbps" else band
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val prefs = App.instance.prefs
        if (prefs.receiving && prefs.startOnBoot && i.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            ReceiverService.start(c)
        }
    }
}
