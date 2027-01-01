package com.aircast.desktop

import com.aircast.core.AccessControl
import com.aircast.core.AccessMode
import com.aircast.core.AirPlayNative
import com.aircast.core.Cast
import com.aircast.core.CastReceiver
import com.aircast.core.CastSession
import com.aircast.core.CastSink
import com.aircast.core.DlnaRenderer
import com.aircast.core.HttpServer
import com.aircast.core.Ssdp
import com.aircast.core.SsdpResponder
import com.aircast.core.WebPages
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URLEncoder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Runs every way to connect, and follows the network as it comes, goes and changes. */
class Receiver(private val settings: Settings, private val changed: () -> Unit) {
    val access = AccessControl(settings)
    val screens = CopyOnWriteArrayList<Screen>()
    val media = MediaPlayer(::mediaChanged)
    @Volatile var music: AirPlay.Music? = null; private set

    @Volatile var address: InetAddress? = null; private set
    /** For typing into a browser, such as 192.168.1.20:8080. */
    @Volatile var webAddress: String? = null; internal set
    @Volatile var problems: List<String> = emptyList(); private set

    /** How many lines of picture to ask Apple devices for. */
    @Volatile var displayHeight = 1080

    private val work = Executors.newSingleThreadScheduledExecutor { Thread(it, "AirCast-receiver").apply { isDaemon = true } }
    private var http: HttpServer? = null
    private var https: HttpServer? = null
    private var dlna: DlnaRenderer? = null
    private var ssdp: SsdpResponder? = null
    private var airPlay: AirPlay? = null

    fun start() {
        work.execute { startAll() }
        work.scheduleWithFixedDelay({ runCatching { if (findAddress() != address) restartNow() else if (airPlay == null && address != null) startAirPlay() } }, 5, 5, TimeUnit.SECONDS)
    }

    fun restart() { work.execute(::restartNow) }
    fun close() { access.cancel(); work.submit { stopAll() }.runCatching { get(5, TimeUnit.SECONDS) }; work.shutdownNow() }
    private fun restartNow() { stopAll(); startAll() }

    private fun mediaChanged() { dlna?.changed(); changed() }

    private fun startAll() {
        val local = findAddress()
        address = local
        problems = emptyList()
        if (local == null) { changed(); return }
        fun part(name: String, start: () -> Unit) = try { start() } catch (e: Exception) { System.err.println("AirCast: $name did not start: $e"); problems = problems + name }

        val receiver = CastReceiver(access, { settings.fps }, ::openCast)
        val web = WebPages({ settings.name }, id = settings.uuid)
        part("Browser sharing") {
            https = HttpServer(Cast.PORT, settings.identity().serverContext(), "AirCast-https", onWebSocket = { r, ws -> if (r.path == Cast.PATH) receiver.serve(ws) }) { web.secure(it) }
        }
        media.onEnded = null
        dlna = DlnaRenderer(settings.name, settings.uuid, media) { from, ask ->
            // An address can move to another device, so it is trusted for some hours only.
            val ip = from.hostAddress.orEmpty()
            access.mode == AccessMode.OPEN || access.isKnown("ip:$ip") || (ask && access.ask("ip:$ip", "A DLNA app at $ip", "DLNA", 25_000, source = ip, guest = true))
        }.also { d -> media.onEnded = d::playNext }
        part("Local web page") { http = HttpServer(8080, name = "AirCast-http") { r -> dlna?.handle(r) ?: web.plain(r, https?.port) } }
        part("Discovery") {
            val targets = LinkedHashMap<String, SsdpResponder.Target>()
            dlna?.types?.forEach { targets[it] = SsdpResponder.Target("http://${local.hostAddress}:${http?.port}/dlna/device.xml") }
            https?.let {
                targets[Ssdp.AIRCAST_TYPE] = SsdpResponder.Target("https://${local.hostAddress}:${it.port}/", mapOf(
                    "X-AirCast-Name" to URLEncoder.encode(settings.name, "UTF-8").replace("+", "%20"), "X-AirCast-Id" to settings.uuid))
            }
            ssdp = SsdpResponder(local, settings.uuid, targets)
        }
        startAirPlay()
        webAddress = http?.let { "${local.hostAddress}:${it.port}" }
        changed()
    }

    private fun startAirPlay() {
        val a = AirPlay(this, settings)
        val problem = "AirPlay"
        if (a.start()) { airPlay = a; if (problem in problems) { problems = problems - problem; changed() } }
        else if (problem !in problems) { problems = problems + problem; changed() }
    }

    private fun stopAll() {
        access.cancel()
        airPlay?.stop(); airPlay = null
        ssdp?.close(); ssdp = null
        dlna?.close(); dlna = null
        https?.close(); https = null
        http?.close(); http = null
        webAddress = null
        screens.toList().forEach { it.end() }
    }

    fun showMusic(m: AirPlay.Music?) { music = m; changed() }

    /** Back to the start page: ends whatever is showing. */
    fun endAll() { screens.toList().forEach { it.end() }; if (media.isActive) media.closeHere(); airPlay?.stopMusicHere() }

    // --- Screens ---

    fun open(name: String, via: String, askKeyFrame: () -> Unit, disconnect: () -> Unit): Screen? = synchronized(screens) {
        if (screens.size >= 4) return null
        if (media.isActive) media.closeHere()
        screens.forEach { it.mute(true) } // the newest one has the sound
        Screen(name, via, settings.delayMs, askKeyFrame, disconnect) { screens -= it; screens.lastOrNull()?.mute(false); changed() }.also { screens += it }
    }.also { changed() }

    private fun openCast(from: CastSession): CastSink? {
        val via = when (from.kind) { "browser" -> "Browser"; "android" -> "Android"; else -> "AirCast TV" }
        val s = open(from.name, via, from::requestKeyFrame) { Thread { from.end("Stopped on the computer") }.start() } ?: return null
        return object : CastSink {
            override fun onVideoFormat(format: Cast.VideoFormat) = s.videoFormat(format)
            override fun onAudioFormat(format: Cast.AudioFormat) = s.soundFormat(AudioOutput.Coding.PCM, format.rate, format.channels)
            override fun onVideo(ptsUs: Long, key: Boolean, data: ByteArray) = s.video(ptsUs, key, data)
            override fun onAudio(ptsUs: Long, pcm: ByteArray) = s.sound(ptsUs, pcm)
            override fun onEnd() = s.finished()
        }
    }

    companion object {
        private val VIRTUAL = listOf("docker", "br-", "veth", "virbr", "vmnet", "vbox", "utun", "tun", "tap", "zt", "tailscale", "wg", "vethernet", "hyper-v", "wsl", "virtual")

        /** This computer's address at home: the one that traffic leaves from, unless that is a VPN. */
        fun findAddress(): InetAddress? = runCatching {
            val all = NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint && it.supportsMulticast() }
                .filterNot { n -> VIRTUAL.any { n.name.lowercase().startsWith(it) || it in n.displayName.orEmpty().lowercase() } }
                .flatMap { it.inetAddresses.asSequence() }.filter { it is Inet4Address && !it.isLinkLocalAddress }.toList()
            val usual = java.net.DatagramSocket().use { it.connect(InetAddress.getByName("192.0.2.1"), 9); it.localAddress } // sends nothing
            all.firstOrNull { it == usual } ?: all.firstOrNull { it.isSiteLocalAddress } ?: all.firstOrNull()
        }.getOrNull()

        /** Unpacks the AirPlay library that is inside the app. */
        fun loadNative() {
            val file = when (Computer.kind) { Computer.Kind.WINDOWS -> "aircast.dll"; Computer.Kind.MAC -> "libaircast.dylib"; Computer.Kind.LINUX -> "libaircast.so" }
            val data = Receiver::class.java.getResourceAsStream("/native/$file") ?: throw UnsatisfiedLinkError("This build has no $file")
            val folder = kotlin.io.path.createTempDirectory("aircast") // new and private to this user
            val target = folder.resolve(file).toFile()
            data.use { i -> target.outputStream().use { i.copyTo(it) } }
            target.deleteOnExit(); folder.toFile().deleteOnExit()
            AirPlayNative.load(target.absolutePath)
        }
    }
}
