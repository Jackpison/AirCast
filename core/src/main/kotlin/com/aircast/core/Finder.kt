package com.aircast.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Finds AirCast on the home network, in every way at once, because each of them fails on some routers: asking all AirCast
 * devices ([Ssdp]), asking for AirPlay as an iPhone does, and trying every address nearby for AirCast's web page.
 */
object Finder {
    const val WEB_PORT = 8080
    private val WAYS = listOf("ask", "airplay", "airplay-direct", "known", "look")

    /** [id] is empty when the device did not say; it then counts as the device at [host]. */
    data class Receiver(val id: String, val name: String, val host: String, val port: Int)

    /** What each way of the last search heard, for a problem report. */
    @Volatile var lastSearch: List<String> = listOf("no search yet"); private set

    /** Why there is no AirCast at an address. */
    enum class Missing { UNREACHABLE, NOT_OPEN }

    /**
     * Calls [found] once per device, from any thread. Blocks until it is done, a few seconds later. [known] is tried first.
     * Returns how many other devices this one could reach. If that is only the router, the router keeps its devices apart.
     */
    fun search(local: InetAddress?, known: String? = null, seconds: Int = 5, found: (Receiver) -> Unit): Int {
        val seen = ConcurrentHashMap.newKeySet<String>()
        val alive = ConcurrentHashMap.newKeySet<String>()
        val heard = ConcurrentHashMap<String, Int>()
        fun count(way: String) { heard.merge(way, 1, Int::plus) }
        val began = System.nanoTime()
        fun report(r: Receiver) { alive += r.host; if (seen.add(r.host)) found(r) }
        val own = local?.hostAddress
        val visited = ConcurrentHashMap.newKeySet<String>()
        fun visitOnce(host: String) { if (host != own && host !in seen && visited.add(host)) at(host)?.let(::report) }
        val failed = ConcurrentHashMap<String, String>()
        val ways = listOf<Pair<String, () -> Unit>>(
            "ask" to { Ssdp.search(Ssdp.AIRCAST_TYPE, local, seconds) { f -> count("ask"); answered(f)?.let(::report) } },
            "airplay" to { airPlay(local, seconds, 5353) { count("airplay"); alive += it.hostAddress!!; thread(isDaemon = true) { runCatching { visitOnce(it.hostAddress!!) } } } },
            // Where the port above is not to be had, or the router drops answers to everyone, this asks for an answer to itself.
            "airplay-direct" to { airPlay(local, seconds, 0) { count("airplay-direct"); alive += it.hostAddress!!; thread(isDaemon = true) { runCatching { visitOnce(it.hostAddress!!) } } } },
            "known" to { if (!known.isNullOrEmpty()) { visitOnce(known); if (known in seen) count("known") } },
            "look" to {
                Thread.sleep(700) // the quick ways are usually enough
                if (seen.isEmpty() && local is Inet4Address && local.isSiteLocalAddress) look(neighbours(local), WEB_PORT, { count("look"); alive += it.hostAddress!! }, ::report)
            },
        ).map { (name, way) -> thread(name = "AirCast-$name", isDaemon = true) { runCatching(way).onFailure { failed[name] = it.javaClass.simpleName + ": " + it.message } } }
        ways.forEach { it.join() }
        lastSearch = listOf("${seen.size} found, ${alive.size} devices answered, in ${(System.nanoTime() - began) / 1_000_000} ms, from ${own ?: "no address"}") +
            WAYS.map { "$it: ${failed[it] ?: "${heard[it] ?: 0} answers"}" }
        return alive.size
    }

    /** AirCast at an address that somebody typed, or null. Without a [port], all that AirCast may have taken are tried. */
    fun at(host: String, port: Int? = null): Receiver? =
        (port?.let(::listOf) ?: (WEB_PORT until WEB_PORT + 5)).firstNotNullOfOrNull { p ->
            try { visit(InetAddress.getByName(host), p) } catch (e: ConnectException) { null } catch (e: IOException) { if (p == WEB_PORT) return null else null }
        }

    /** What to tell somebody who typed [host] when [at] found nothing there. */
    fun missing(host: String): Missing = try {
        Socket().use { it.connect(InetSocketAddress(host, WEB_PORT), 3000) }
        Missing.NOT_OPEN
    } catch (e: IOException) { if (refused(e)) Missing.NOT_OPEN else Missing.UNREACHABLE }

    /** What is at an address that somebody typed or scanned. */
    sealed interface Place
    data class Here(val receiver: Receiver) : Place
    /** Nothing there, but these are on the network. The router may have given the TV another address. */
    data class Elsewhere(val receivers: List<Receiver>) : Place
    data object NotOpen : Place
    /** [others] says whether any other device but the router answered. */
    data class Silent(val others: Boolean) : Place

    /**
     * Does not give up at the first silence: a TV whose radio saves power may miss the first calls, and the search wakes it
     * and learns whether it has moved. Blocks for up to some twenty seconds if nothing is there.
     */
    fun locate(host: String, at: () -> Receiver?, missing: () -> Missing, search: ((Receiver) -> Unit) -> Int): Place {
        at()?.let { return Here(it) }
        if (missing() == Missing.NOT_OPEN) return NotOpen
        val found = java.util.Collections.synchronizedList(ArrayList<Receiver>())
        val answered = search { found += it }
        val all = synchronized(found) { found.toList() }
        (all.firstOrNull { it.host == host } ?: at())?.let { return Here(it) }
        return if (all.isNotEmpty()) Elsewhere(all) else Silent(answered > 1)
    }

    /** A refusal comes from a device that is there. "No route" is an exception of the same kind on some systems. */
    private fun refused(e: Exception) = e is ConnectException && e !is NoRouteToHostException && e.message.orEmpty().let { "refused" in it || "ECONNREFUSED" in it }

    /** Asks for AirPlay receivers, as an iPhone does, and reports the address of everyone who answers. */
    internal fun airPlay(local: InetAddress?, seconds: Int, port: Int, group: InetAddress = InetAddress.getByName("224.0.0.251"), groupPort: Int = 5353, heard: (InetAddress) -> Unit) {
        val name = listOf("_airplay", "_tcp", "local")
        val question = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0)) // one question
            name.forEach { write(it.length); write(it.toByteArray()) }
            write(byteArrayOf(0, 0, 12, if (port == 0) 0x80.toByte() else 0, 1)) // PTR, IN, and whether the answer should come here only
        }.toByteArray()
        MulticastSocket(null as SocketAddress?).use { s ->
            s.reuseAddress = true
            s.bind(InetSocketAddress(port))
            val nic = local?.let(NetworkInterface::getByInetAddress)
            if (nic != null) s.networkInterface = nic
            if (port != 0) s.joinGroup(InetSocketAddress(group, port), nic)
            s.timeToLive = 255
            s.soTimeout = 200
            val seen = HashSet<InetAddress>()
            val buffer = ByteArray(9000)
            val end = System.nanoTime() + seconds * 1_000_000_000L
            var next = System.nanoTime()
            var pause = 300_000_000L
            while (System.nanoTime() < end) {
                if (System.nanoTime() >= next) {
                    runCatching { s.send(DatagramPacket(question, question.size, group, groupPort)) }
                    next = System.nanoTime() + pause; pause *= 2
                }
                val p = DatagramPacket(buffer, buffer.size)
                try { s.receive(p) } catch (e: SocketTimeoutException) { continue }
                val answer = p.length > 12 && buffer[2].toInt() and 0x80 != 0
                if (answer && p.address != local && String(buffer, 0, p.length, Charsets.ISO_8859_1).contains("_airplay") && seen.add(p.address)) heard(p.address)
            }
        }
    }

    private fun answered(f: Ssdp.Found): Receiver? {
        val port = runCatching { URI(f.location!!).port }.getOrNull()?.takeIf { it > 0 } ?: return null
        val name = f.headers["x-aircast-name"]?.let { n -> runCatching { URLDecoder.decode(n.replace("+", "%2B"), "UTF-8") }.getOrNull() }
        return Receiver(f.headers["x-aircast-id"].orEmpty(), name ?: "AirCast", f.address.hostAddress!!, port)
    }

    /** The up to 254 addresses that share the first three numbers with [local], which is all of a normal home network. */
    internal fun neighbours(local: InetAddress): List<InetAddress> {
        val own = local.address
        return (1..254).filter { it != own[3].toInt() and 0xFF }.map { InetAddress.getByAddress(byteArrayOf(own[0], own[1], own[2], it.toByte())) }
    }

    internal fun look(addresses: List<InetAddress>, port: Int, alive: (InetAddress) -> Unit = {}, found: (Receiver) -> Unit) {
        val pool = Executors.newFixedThreadPool(8) { r -> Thread(r, "AirCast-look").apply { isDaemon = true } }
        try {
            open(addresses, port, alive) { a -> pool.execute { runCatching { visit(a, port) }.getOrNull()?.let(found) } }
        } finally { pool.shutdown(); pool.awaitTermination(4, TimeUnit.SECONDS) }
    }

    /** Reports the addresses where something listens on [port], and all that answer in any way. */
    private fun open(addresses: List<InetAddress>, port: Int, alive: (InetAddress) -> Unit, listening: (InetAddress) -> Unit) = Selector.open().use { selector ->
        val opened = ArrayList<SocketChannel>()
        val left = ArrayDeque(addresses)
        try {
            var end = Long.MAX_VALUE
            while (true) {
                // A few at a time, as some routers and phones cannot take so many new connections at once.
                repeat(12) {
                    val a = left.removeFirstOrNull() ?: return@repeat
                    runCatching {
                        val c = SocketChannel.open()
                        opened += c
                        c.configureBlocking(false)
                        if (c.connect(InetSocketAddress(a, port))) { alive(a); listening(a) } else c.register(selector, SelectionKey.OP_CONNECT, a)
                    }.onFailure { if (it is Exception && refused(it)) alive(a) }
                }
                // A TV stick saves power between two pictures of the network, and may hear only the third call, seconds later.
                if (left.isEmpty() && end == Long.MAX_VALUE) end = System.nanoTime() + 3_300_000_000L
                val wait = if (left.isEmpty()) (end - System.nanoTime()) / 1_000_000 else 40
                if (wait <= 0 || (left.isEmpty() && selector.keys().none { it.isValid })) break
                selector.select(wait)
                val ready = selector.selectedKeys().iterator()
                while (ready.hasNext()) {
                    val key = ready.next(); ready.remove()
                    val a = key.attachment() as InetAddress
                    val c = key.channel() as SocketChannel
                    try { if (c.finishConnect()) { alive(a); listening(a) } } catch (e: IOException) { if (refused(e)) alive(a) }
                    key.cancel()
                    runCatching { c.close() }
                }
            }
        } finally { opened.forEach { runCatching { it.close() } } }
    }

    private fun visit(a: InetAddress, port: Int): Receiver? {
        val c = URL("http://${a.hostAddress}:$port/").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 3000; c.instanceFollowRedirects = false
        try {
            if (c.responseCode != 200) return null
            val page = c.inputStream.use { s ->
                val data = ByteArray(16 * 1024)
                var n = 0
                while (n < data.size) { val r = s.read(data, n, data.size - n); if (r < 0) break; n += r }
                String(data, 0, n)
            }
            return read(page, a.hostAddress!!, c.getHeaderField(WebPages.ID_HEADER).orEmpty())
        } finally { c.disconnect() }
    }

    /** What AirCast's page on http:// says. Only a link back to the same device counts. */
    internal fun read(page: String, host: String, id: String): Receiver? {
        if (!page.contains("alt=\"AirCast\"")) return null
        val name = Regex("<title>Share to (.*?)</title>").find(page)?.groupValues?.get(1) ?: return null
        val port = Regex("href=\"https://${Regex.escape(host)}:(\\d{1,5})/\"").find(page)?.groupValues?.get(1)?.toInt()?.takeIf { it in 1..65535 } ?: return null
        val plain = name.replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        return Receiver(id.take(64), plain.take(80).ifBlank { "AirCast" }, host, port)
    }

    /** Where a question to everyone on the network of [local] goes, besides the multicast group. */
    internal fun broadcast(local: InetAddress): InetAddress? =
        NetworkInterface.getByInetAddress(local)?.interfaceAddresses?.firstOrNull { it.address == local }?.broadcast
}
