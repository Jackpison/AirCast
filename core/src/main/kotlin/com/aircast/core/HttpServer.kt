package com.aircast.core

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext

class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val body: ByteArray,
    val remote: InetAddress,
    val local: InetAddress,
) {
    fun header(name: String): String? = headers[name.lowercase()]

    /** False when a page from another site made this request on the visitor's behalf. */
    val isSameOrigin: Boolean
        get() {
            val origin = header("origin") ?: return true
            return origin.substringAfter("://", "") == header("host")
        }
}

class HttpResponse(
    val status: Int = 200,
    val type: String = "text/plain; charset=utf-8",
    val body: ByteArray = ByteArray(0),
    val headers: Map<String, String> = emptyMap(),
    /** When set, this is sent instead of [body], and [length] says how much of it. */
    val stream: InputStream? = null,
    val length: Long = body.size.toLong(),
) {
    companion object {
        fun text(status: Int, text: String) = HttpResponse(status, body = text.toByteArray())
        fun redirect(to: String) = HttpResponse(302, headers = mapOf("Location" to to))
    }
}

/** Small HTTP/1.1 server with WebSocket support, one thread per connection. For the local network only. */
class HttpServer(
    preferredPort: Int,
    private val tls: SSLContext? = null,
    private val name: String = "AirCast-http",
    private val onWebSocket: ((HttpRequest, WebSocket) -> Unit)? = null,
    private val handler: (HttpRequest) -> HttpResponse,
) : Closeable {
    @Volatile private var server: ServerSocket = bind(preferredPort)
    @Volatile private var closed = false
    private val clients: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private val count = AtomicInteger()

    val port: Int = server.localPort

    init {
        thread("$name-accept") {
            while (!closed) {
                val socket = try { server.accept() } catch (e: IOException) { if (!closed) reopen(); continue }
                // One device must not be able to use up every connection.
                if (count.get() >= MAX_CONNECTIONS || clients.count { it.inetAddress == socket.inetAddress } >= MAX_PER_CLIENT) { runCatching { socket.close() }; continue }
                count.incrementAndGet()
                clients += socket
                thread(name) {
                    try { serve(socket) } catch (_: Exception) {
                        // A broken connection only ends itself.
                    } catch (_: StackOverflowError) {
                        // So does one that sends something nested without end.
                    } finally {
                        runCatching { socket.close() }
                        clients -= socket
                        count.decrementAndGet()
                    }
                }
            }
        }
    }

    private fun open(port: Int) = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port), 16) }

    /** Android can take a listening socket away, for example while the device sleeps. Others know this port, so it stays the same. */
    private fun reopen() {
        try {
            Thread.sleep(PAUSE)
            runCatching { server.close() }
            val s = open(port)
            server = s
            if (closed) s.close()
        } catch (_: IOException) {} // the next round tries again
    }

    private fun bind(preferred: Int): ServerSocket {
        // When another program has the port, the next one in line keeps the address the same at every start, and with it
        // the certificate a browser has accepted. Any free port is the last resort.
        if (preferred != 0) for (port in preferred until preferred + 5) try { return open(port) } catch (_: IOException) {}
        return open(0)
    }

    private fun thread(name: String, block: () -> Unit) = Thread(block, name).apply { isDaemon = true; start() }

    private fun serve(raw: Socket) {
        raw.soTimeout = IDLE_TIMEOUT
        raw.tcpNoDelay = true
        val socket = if (tls == null) raw else {
            (tls.socketFactory.createSocket(raw, null, raw.port, true) as javax.net.ssl.SSLSocket).apply {
                useClientMode = false
                enabledProtocols = TlsIdentity.modern(supportedProtocols)
                startHandshake()
            }
        }
        val input = BufferedInputStream(socket.getInputStream(), 32 * 1024)
        while (true) {
            val request = readRequest(input, socket) ?: return
            if (!isAddressHost(request.header("host"))) {
                // Answering only to plain addresses defeats DNS rebinding from malicious web pages.
                write(socket, HttpResponse.text(421, "Open this page by its IP address"), false, request.method)
                return
            }
            if (request.header("upgrade")?.lowercase() == "websocket") {
                upgrade(request, socket, input)
                return
            }
            val keepAlive = request.header("connection")?.lowercase() != "close"
            val response = try { handler(request) } catch (e: Exception) { HttpResponse.text(500, "Internal error") }
            write(socket, response, keepAlive, request.method)
            if (!keepAlive) return
        }
    }

    private fun upgrade(request: HttpRequest, socket: Socket, input: InputStream) {
        val key = request.header("sec-websocket-key")
        val accept = onWebSocket
        if (accept == null || key == null) return write(socket, HttpResponse.text(400, "No WebSocket here"), false, "GET")
        if (!request.isSameOrigin) return write(socket, HttpResponse.text(403, "Wrong origin"), false, "GET")
        val out = socket.getOutputStream()
        out.write(
            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: ${WebSocket.acceptKey(key)}\r\n\r\n").toByteArray(),
        )
        out.flush()
        WebSocket(socket, input, isClient = false).use { accept(request, it) }
    }

    private fun readRequest(input: InputStream, socket: Socket): HttpRequest? {
        val head = readHead(input) ?: return null
        val lines = head.split("\r\n", "\n")
        val parts = lines[0].split(' ')
        if (parts.size != 3) throw IOException("Bad request line")
        val headers = HashMap<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        if (headers["expect"]?.lowercase() == "100-continue") {
            socket.getOutputStream().apply { write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()); flush() }
        }
        val body = if (headers["transfer-encoding"]?.lowercase() == "chunked") readChunked(input)
        else readExactly(input, checkLength(headers["content-length"]?.toLongOrNull() ?: 0))
        val target = parts[1]
        val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")) }
        return HttpRequest(parts[0], decode(target.substringBefore('?').replace("+", "%2B")), query, headers, body,
            socket.inetAddress, socket.localAddress)
    }

    private fun write(socket: Socket, r: HttpResponse, keepAlive: Boolean, method: String) {
        val head = StringBuilder("HTTP/1.1 ${r.status} ${REASONS[r.status] ?: "Status"}\r\n")
        head.append("Content-Type: ${r.type}\r\nContent-Length: ${r.length}\r\n")
        head.append("Connection: ${if (keepAlive) "keep-alive" else "close"}\r\nX-Content-Type-Options: nosniff\r\n")
        r.headers.forEach { (k, v) -> head.append(k).append(": ").append(v).append("\r\n") }
        head.append("\r\n")
        val out = socket.getOutputStream()
        out.write(head.toString().toByteArray())
        r.stream.use { stream ->
            if (method != "HEAD") {
                if (stream == null) out.write(r.body) else {
                    val buffer = ByteArray(64 * 1024)
                    var left = r.length
                    while (left > 0) {
                        val n = stream.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                        if (n < 0) throw EOFException()
                        out.write(buffer, 0, n)
                        left -= n
                    }
                }
            }
        }
        out.flush()
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
        clients.forEach { runCatching { it.close() } }
    }

    internal companion object {
        const val PAUSE = 500L
        const val MAX_CONNECTIONS = 48
        const val MAX_PER_CLIENT = 16
        const val MAX_HEAD = 32 * 1024
        const val MAX_BODY = 2L * 1024 * 1024
        const val IDLE_TIMEOUT = 30_000

        val REASONS = mapOf(
            200 to "OK", 206 to "Partial Content", 302 to "Found", 400 to "Bad Request", 401 to "Unauthorized",
            403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed", 412 to "Precondition Failed",
            413 to "Payload Too Large", 421 to "Misdirected Request", 500 to "Internal Server Error",
        )

        fun isAddressHost(host: String?): Boolean {
            if (host == null) return true // HTTP/1.0 control points
            if (host.startsWith("[")) return true
            val name = host.substringBeforeLast(':', host)
            return name == "localhost" || (name.count { it == '.' } == 3 && name.all { it.isDigit() || it == '.' })
        }

        fun readHead(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            var newlines = 0
            while (true) {
                val b = input.read()
                if (b < 0) return if (out.size() == 0) null else throw EOFException()
                if (b == '\n'.code) { if (++newlines == 2) break } else if (b != '\r'.code) newlines = 0
                if (out.size() == 0 && (b == '\n'.code || b == '\r'.code)) { newlines = 0; continue }
                out.write(b)
                if (out.size() > MAX_HEAD) throw IOException("Header too large")
            }
            return out.toString("UTF-8").trimEnd()
        }

        fun checkLength(n: Long): Int = if (n in 0..MAX_BODY) n.toInt() else throw IOException("Body too large")

        fun readExactly(input: InputStream, n: Int): ByteArray {
            val data = ByteArray(n)
            var at = 0
            while (at < n) {
                val r = input.read(data, at, n - at)
                if (r < 0) throw EOFException()
                at += r
            }
            return data
        }

        private fun readLine(input: InputStream): String {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) throw EOFException()
                if (b == '\n'.code) return sb.toString().trim()
                sb.append(b.toChar())
                if (sb.length > 1024) throw IOException("Line too long")
            }
        }

        private fun readChunked(input: InputStream): ByteArray {
            val out = ByteArrayOutputStream()
            while (true) {
                val size = readLine(input).substringBefore(';').toLongOrNull(16) ?: throw IOException("Bad chunk")
                if (size == 0L) break
                checkLength(size + out.size())
                out.write(readExactly(input, size.toInt()))
                readLine(input)
            }
            while (readLine(input).isNotEmpty()) Unit
            return out.toByteArray()
        }

        fun decode(s: String): String = try { URLDecoder.decode(s, "UTF-8") } catch (e: IllegalArgumentException) { s }
    }
}
