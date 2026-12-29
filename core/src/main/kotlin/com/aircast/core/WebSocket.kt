package com.aircast.core

import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom

/** One side of an open WebSocket (RFC 6455). Reading is single threaded, sending is thread safe. */
class WebSocket internal constructor(
    private val socket: Socket,
    input: InputStream,
    private val isClient: Boolean,
    /** What lies beneath an encrypted [socket], if known. Closing that first frees a write that is stuck. */
    private val wire: Socket? = null,
) : Closeable {
    sealed interface Message
    class Text(val text: String) : Message
    class Binary(val data: ByteArray) : Message

    /** Largest message to accept, in bytes. Small until the peer has been let in. */
    @Volatile var maxMessage = 16 * 1024

    val remoteAddress: String get() = socket.inetAddress?.hostAddress ?: ""

    private val input = DataInputStream(input)
    private val output = socket.getOutputStream()
    private val random = SecureRandom()

    @Volatile var isClosed = false
        private set

    /** Blocks for the next message. Returns null once the peer has closed. */
    fun receive(): Message? {
        var type = 0
        var assembled = ByteArray(0)
        try {
            while (true) {
                val b0 = input.readUnsignedByte()
                val b1 = input.readUnsignedByte()
                val op = b0 and 0x0F
                val masked = b1 and 0x80 != 0
                if (b0 and 0x70 != 0 || masked == isClient) throw IOException("Bad WebSocket frame")
                var length = (b1 and 0x7F).toLong()
                if (length == 126L) length = input.readUnsignedShort().toLong()
                else if (length == 127L) length = input.readLong()
                if (length < 0 || length + assembled.size > maxMessage) throw IOException("WebSocket message too large")
                val mask = if (masked) ByteArray(4).also { input.readFully(it) } else null
                if (op >= OP_CLOSE && (length > 125 || b0 and 0x80 == 0)) throw IOException("Bad WebSocket control frame")
                val data = ByteArray(length.toInt())
                input.readFully(data)
                if (mask != null) applyMask(data, mask)
                when (op) {
                    OP_CLOSE -> { close(); return null }
                    OP_PING -> send(OP_PONG, data)
                    OP_PONG -> {}
                    OP_CONTINUE, OP_TEXT, OP_BINARY -> {
                        if ((op == OP_CONTINUE) == (type == 0)) throw IOException("Bad WebSocket sequence")
                        if (op != OP_CONTINUE) type = op
                        assembled = if (assembled.isEmpty()) data else assembled + data
                        if (b0 and 0x80 != 0) {
                            return if (type == OP_TEXT) Text(String(assembled, Charsets.UTF_8)) else Binary(assembled)
                        }
                    }
                    else -> throw IOException("Unknown WebSocket opcode $op")
                }
            }
        } catch (e: EOFException) {
            close()
            return null
        } catch (e: IOException) {
            val wasClosed = isClosed
            close()
            if (wasClosed) return null
            throw e
        }
    }

    fun send(text: String) = send(OP_TEXT, text.toByteArray())
    fun send(data: ByteArray) = send(OP_BINARY, data)
    fun ping() = send(OP_PING, ByteArray(0))

    private fun send(op: Int, payload: ByteArray) {
        if (isClosed) throw IOException("WebSocket is closed")
        val n = payload.size
        val extended = if (n < 126) 0 else if (n < 65536) 2 else 8
        val head = 2 + extended + if (isClient) 4 else 0
        val frame = ByteArray(head + n)
        frame[0] = (0x80 or op).toByte()
        frame[1] = ((if (isClient) 0x80 else 0) or (if (extended == 0) n else if (extended == 2) 126 else 127)).toByte()
        for (i in 0 until extended) frame[1 + extended - i] = (n.toLong() ushr (8 * i)).toByte()
        payload.copyInto(frame, head)
        if (isClient) {
            val mask = ByteArray(4).also { random.nextBytes(it) }
            mask.copyInto(frame, head - 4)
            for (i in 0 until n) frame[head + i] = (frame[head + i].toInt() xor mask[i and 3].toInt()).toByte()
        }
        synchronized(output) {
            output.write(frame)
            output.flush()
        }
    }

    /** Says goodbye if the socket is free, then closes it. Never blocks behind a stalled sender. */
    override fun close() {
        if (isClosed) return
        isClosed = true
        runCatching { wire?.close() } // an encrypted socket alone would wait for its last write, which may never end
        runCatching { socket.close() }
    }

    fun setReadTimeout(millis: Int) { socket.soTimeout = millis }

    internal companion object {
        const val MAX_MEDIA_MESSAGE = 16 * 1024 * 1024
        const val OP_CONTINUE = 0
        const val OP_TEXT = 1
        const val OP_BINARY = 2
        const val OP_CLOSE = 8
        const val OP_PING = 9
        const val OP_PONG = 10

        fun applyMask(data: ByteArray, mask: ByteArray) {
            for (i in data.indices) data[i] = (data[i].toInt() xor mask[i and 3].toInt()).toByte()
        }

        fun acceptKey(key: String): String = base64(
            MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
        )
    }
}

/** java.util.Base64 needs Android 8. */
internal fun base64(data: ByteArray): String {
    val abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val out = StringBuilder()
    for (i in data.indices step 3) {
        val left = data.size - i
        var v = (data[i].toInt() and 0xFF) shl 16
        if (left > 1) v = v or ((data[i + 1].toInt() and 0xFF) shl 8)
        if (left > 2) v = v or (data[i + 2].toInt() and 0xFF)
        out.append(abc[v shr 18]).append(abc[v shr 12 and 63])
        out.append(if (left > 1) abc[v shr 6 and 63] else '=').append(if (left > 2) abc[v and 63] else '=')
    }
    return out.toString()
}

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
