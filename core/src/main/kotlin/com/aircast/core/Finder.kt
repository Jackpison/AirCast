package com.aircast.core

import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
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
 * Finds AirCast on the home network. Asking everyone at once ([Ssdp]) is quick, but many routers do not pass such
 * questions on between Wi-Fi devices. When nobody answers, every address nearby is tried for AirCast's web page.
 */
object Finder {
    const val WEB_PORT = 8080

    /** [id] is empty when the device did not say; it then counts as the device at [host]. */
    data class Receiver(val id: String, val name: String, val host: String, val port: Int)

    /** Calls [found] once per device, from any thread. Blocks until it is done, a few seconds later. */
    fun search(local: InetAddress?, seconds: Int = 4, found: (Receiver) -> Unit) {
        val seen = ConcurrentHashMap.newKeySet<String>()
        fun report(r: Receiver) { if (seen.add(r.host)) found(r) }
        val asking = thread(name = "AirCast-ask", isDaemon = true) {
            runCatching { Ssdp.search(Ssdp.AIRCAST_TYPE, local, seconds) { f -> answered(f)?.let(::report) } }
        }
        asking.join(1500)
        if (seen.isEmpty() && local is Inet4Address && local.isSiteLocalAddress) runCatching { look(neighbours(local), WEB_PORT, ::report) }
        asking.join()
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

    internal fun look(addresses: List<InetAddress>, port: Int, found: (Receiver) -> Unit) {
        val pool = Executors.newFixedThreadPool(8) { r -> Thread(r, "AirCast-look").apply { isDaemon = true } }
        try {
            // In two halves, as some routers and phones cannot take so many new connections at once.
            for (part in addresses.chunked(128)) open(part, port) { a -> pool.execute { runCatching { visit(a, port) }.getOrNull()?.let(found) } }
        } finally { pool.shutdown(); pool.awaitTermination(3, TimeUnit.SECONDS) }
    }

    /** Reports the addresses where something listens on [port]. */
    private fun open(addresses: List<InetAddress>, port: Int, listening: (InetAddress) -> Unit) = Selector.open().use { selector ->
        val waiting = ArrayList<SocketChannel>()
        try {
            for (a in addresses) runCatching {
                val c = SocketChannel.open()
                waiting += c
                c.configureBlocking(false)
                if (c.connect(InetSocketAddress(a, port))) listening(a) else c.register(selector, SelectionKey.OP_CONNECT, a)
            }
            val end = System.nanoTime() + 1_300_000_000L // enough to ask a sleepy device a second time
            while (selector.keys().any { it.isValid }) {
                val left = (end - System.nanoTime()) / 1_000_000
                if (left <= 0) break
                selector.select(left)
                val ready = selector.selectedKeys().iterator()
                while (ready.hasNext()) {
                    val key = ready.next(); ready.remove()
                    val connected = runCatching { (key.channel() as SocketChannel).finishConnect() }.getOrDefault(false)
                    key.cancel()
                    if (connected) listening(key.attachment() as InetAddress)
                }
            }
        } finally { waiting.forEach { runCatching { it.close() } } }
    }

    private fun visit(a: InetAddress, port: Int): Receiver? {
        val c = URL("http://${a.hostAddress}:$port/").openConnection() as HttpURLConnection
        c.connectTimeout = 1000; c.readTimeout = 1500; c.instanceFollowRedirects = false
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
