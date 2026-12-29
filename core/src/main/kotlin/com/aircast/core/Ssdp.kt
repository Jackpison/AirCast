package com.aircast.core

import java.io.Closeable
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/** UPnP discovery. AirCast phones use it to find AirCast TVs too, through [AIRCAST_TYPE]. */
object Ssdp {
    const val AIRCAST_TYPE = "urn:aircast:device:receiver:1"
    const val MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"
    const val MEDIA_SERVER = "urn:schemas-upnp-org:device:MediaServer:1"
    internal const val PORT = 1900
    internal val GROUP: InetAddress = InetAddress.getByName("239.255.255.250")

    class Found(val address: InetAddress, val headers: Map<String, String>) {
        val location get() = headers["location"]
        val usn get() = headers["usn"]
    }

    internal fun sameSubnet(a: ByteArray, b: ByteArray, bits: Int): Boolean {
        if (a.size != b.size || bits !in 1..a.size * 8) return false
        return (0 until bits).all { i -> (a[i / 8].toInt() xor b[i / 8].toInt()) and (0x80 shr i % 8) == 0 }
    }

    fun parse(text: String): Pair<String, Map<String, String>> {
        val lines = text.split("\r\n", "\n")
        val headers = HashMap<String, String>()
        for (l in lines.drop(1)) {
            val c = l.indexOf(':')
            if (c > 0) headers[l.substring(0, c).trim().lowercase()] = l.substring(c + 1).trim()
        }
        return lines[0] to headers
    }

    /** Searches for [seconds] and calls [found] once per distinct device. Blocks. */
    fun search(type: String, local: InetAddress?, seconds: Int = 3, found: (Found) -> Unit) {
        val seen = HashSet<String>()
        MulticastSocket(InetSocketAddress(local, 0)).use { socket ->
            if (local != null) NetworkInterface.getByInetAddress(local)?.let { socket.networkInterface = it }
            socket.timeToLive = 4
            socket.broadcast = true
            val everyone = local?.let(Finder::broadcast) // passes routers that hold multicast back
            val query = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\n" +
                "MX: 1\r\nST: $type\r\n\r\n").toByteArray()
            val end = System.nanoTime() + seconds * 1_000_000_000L
            var nextQuery = 0L
            var sent = 0
            val buffer = ByteArray(4096)
            socket.soTimeout = 200
            while (System.nanoTime() < end) {
                if (sent < 3 && System.nanoTime() > nextQuery) {
                    // One way may be closed while the other works.
                    val sentTo = listOfNotNull(GROUP, everyone).count { to -> runCatching { socket.send(DatagramPacket(query, query.size, to, PORT)) }.isSuccess }
                    if (sentTo == 0) throw IOException("The network takes no questions")
                    sent++
                    nextQuery = System.nanoTime() + 500_000_000L
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try { socket.receive(packet) } catch (e: SocketTimeoutException) { continue }
                val (first, headers) = parse(String(packet.data, 0, packet.length, Charsets.UTF_8))
                if (!first.contains(" 200 ") || headers["st"] != type) continue
                val key = headers["usn"] ?: headers["location"] ?: continue
                if (seen.add(key)) found(Found(packet.address, headers))
            }
        }
    }
}

/** Announces this TV on one network interface and answers searches for it. */
class SsdpResponder(
    private val local: InetAddress,
    private val uuid: String,
    /** Search target to the URL and extra headers that describe it. */
    private val targets: Map<String, Target>,
) : Closeable {
    class Target(val location: String, val headers: Map<String, String> = emptyMap())

    private val socket = MulticastSocket(null as java.net.SocketAddress?).apply {
        reuseAddress = true
        bind(InetSocketAddress(Ssdp.PORT))
        networkInterface = NetworkInterface.getByInetAddress(local)
        timeToLive = 4
        joinGroup(InetSocketAddress(Ssdp.GROUP, Ssdp.PORT), NetworkInterface.getByInetAddress(local))
    }
    private val sender = DatagramSocket(InetSocketAddress(local, 0))
    private val subnets = NetworkInterface.getByInetAddress(local)?.interfaceAddresses.orEmpty().mapNotNull { a -> a.address?.let { it to a.networkPrefixLength.toInt() } }

    init {
        Thread(::listen, "AirCast-ssdp").apply { isDaemon = true; start() }
        Thread({
            try {
                repeat(2) { notifyAll("ssdp:alive"); Thread.sleep(400) }
                while (!socket.isClosed) { Thread.sleep(600_000); notifyAll("ssdp:alive") }
            } catch (_: InterruptedException) {} catch (_: IOException) {}
        }, "AirCast-ssdp-alive").apply { isDaemon = true; start() }
    }

    private fun usn(target: String) = if (target == "uuid:$uuid") target else "uuid:$uuid::$target"

    private fun listen() {
        val buffer = ByteArray(4096)
        while (!socket.isClosed) {
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
                // Replies are larger than questions; a forged sender must not turn us against someone on the internet.
                val from = packet.address
                if (!isNearby(from)) continue
                val (first, headers) = Ssdp.parse(String(packet.data, 0, packet.length, Charsets.UTF_8))
                if (!first.startsWith("M-SEARCH") || headers["man"]?.contains("ssdp:discover") != true) continue
                val wanted = headers["st"] ?: continue
                for ((type, target) in targets) {
                    val matches = wanted == type || (wanted == "ssdp:all" && type != Ssdp.AIRCAST_TYPE)
                    if (matches) send(reply(type, target), packet.socketAddress)
                }
            } catch (e: IOException) {
                if (socket.isClosed) return
            }
        }
    }


    private fun isNearby(a: InetAddress) = a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress ||
        subnets.any { (own, bits) -> Ssdp.sameSubnet(own.address, a.address, bits) }

    private fun lines(target: Target) = buildString {
        append("CACHE-CONTROL: max-age=1800\r\nLOCATION: ${target.location}\r\n")
        append("SERVER: Android UPnP/1.0 AirCast/1.0\r\n")
        target.headers.forEach { (k, v) -> append("$k: $v\r\n") }
    }

    private fun reply(type: String, t: Target) =
        "HTTP/1.1 200 OK\r\nST: $type\r\nUSN: ${usn(type)}\r\nEXT:\r\n${lines(t)}\r\n"

    private fun notifyAll(kind: String) {
        for ((type, t) in targets) send(
            "NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nNT: $type\r\nNTS: $kind\r\nUSN: ${usn(type)}\r\n${lines(t)}\r\n",
            InetSocketAddress(Ssdp.GROUP, Ssdp.PORT),
        )
    }

    private fun send(text: String, to: java.net.SocketAddress) {
        val data = text.toByteArray()
        sender.send(DatagramPacket(data, data.size, to))
    }

    override fun close() {
        // Sending is network work, and Android forbids that on the main thread.
        Thread({
            runCatching { notifyAll("ssdp:byebye") }
            sender.close()
            socket.close()
        }, "AirCast-ssdp-bye").start()
    }
}
