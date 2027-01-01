package com.aircast.core

import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** Receives what one connected sender sends. Called on that connection's thread. */
interface CastSink {
    fun onVideoFormat(format: Cast.VideoFormat)
    fun onAudioFormat(format: Cast.AudioFormat)
    fun onVideo(ptsUs: Long, key: Boolean, data: ByteArray)
    fun onAudio(ptsUs: Long, pcm: ByteArray)
    fun onEnd()
}

/** The TV's end of a cast connection. */
class CastSession internal constructor(private val socket: WebSocket, val id: String, val name: String, val kind: String) {
    val address get() = socket.remoteAddress

    fun requestKeyFrame() = say(JSONObject().put("type", "keyframe"))

    fun end(reason: String) {
        say(JSONObject().put("type", "bye").put("reason", reason))
        socket.close()
    }

    private fun say(o: JSONObject) { runCatching { socket.send(o.toString()) } }
}

class CastReceiver(
    private val access: AccessControl,
    /** How many pictures a second to ask for. */
    private val fps: () -> Int = { 60 },
    /** Starts showing a sender, or returns null when there is no room. */
    private val open: (CastSession) -> CastSink?,
) {
    /** Runs one connection to its end. */
    fun serve(ws: WebSocket) {
        ws.setReadTimeout(HELLO_TIMEOUT)
        val hello = (ws.receive() as? WebSocket.Text)?.let { json(it.text) } ?: return
        if (hello.optString("type") != "hello" || hello.optInt("version") != Cast.VERSION) {
            return refuse(ws, "Update AirCast on both devices")
        }
        val id = hello.optString("id").take(64)
        val name = AccessControl.cleanName(hello.optString("name"))
        if (id.length < 16) return refuse(ws, "Missing device id")
        if (!authorize(ws, id, name)) return
        val session = CastSession(ws, id, name, hello.optString("kind"))
        val sink = open(session) ?: return refuse(ws, "The TV is already showing its maximum number of screens")
        try {
            ws.send(JSONObject().put("type", "ok").put("fps", fps()).toString())
            ws.setReadTimeout(SILENCE_TIMEOUT)
            ws.maxMessage = WebSocket.MAX_MEDIA_MESSAGE
            hello.optJSONObject("video")?.let(Cast::videoFormat)?.let(sink::onVideoFormat)
            hello.optJSONObject("audio")?.let(Cast::audioFormat)?.let(sink::onAudioFormat)
            while (true) when (val m = ws.receive() ?: break) {
                is WebSocket.Binary -> {
                    val p = Cast.decode(m.data) ?: continue
                    if (p.kind == Cast.VIDEO) sink.onVideo(p.ptsUs, p.key, p.data)
                    else if (p.kind == Cast.AUDIO) sink.onAudio(p.ptsUs, p.data)
                }
                is WebSocket.Text -> {
                    val o = json(m.text) ?: continue
                    when (o.optString("type")) {
                        "video" -> Cast.videoFormat(o)?.let(sink::onVideoFormat)
                        "audio" -> Cast.audioFormat(o)?.let(sink::onAudioFormat)
                        "bye" -> break
                    }
                }
            }
        } catch (e: IOException) {
            // The sender vanished; onEnd below tidies up.
        } finally {
            sink.onEnd()
        }
    }

    private fun authorize(ws: WebSocket, id: String, name: String): Boolean {
        if (access.mode == AccessMode.OPEN || access.isKnown(id)) return true
        if (access.mode == AccessMode.ASK) {
            ws.send(JSONObject().put("type", "wait").toString())
            if (access.ask(id, name, "AirCast", 30_000, source = ws.remoteAddress)) return true
            refuse(ws, "The TV did not allow this device")
            return false
        }
        ws.setReadTimeout(120_000)
        repeat(5) { attempt ->
            if (access.isLocked) { refuse(ws, "Too many wrong PINs. Try again in a minute"); return false }
            access.showPin()
            ws.send(JSONObject().put("type", "pin").put("retry", attempt > 0).toString())
            val reply = (ws.receive() as? WebSocket.Text)?.let { json(it.text) } ?: return false
            if (access.checkPin(id, name, reply.optString("pin"))) return true
        }
        refuse(ws, "Too many wrong PINs. Try again in a minute")
        return false
    }

    private fun refuse(ws: WebSocket, reason: String) {
        runCatching { ws.send(JSONObject().put("type", "no").put("reason", reason).toString()) }
        ws.close()
    }

    private fun json(text: String) = try { JSONObject(text) } catch (e: JSONException) { null }

    private companion object {
        const val HELLO_TIMEOUT = 10_000
        const val SILENCE_TIMEOUT = 20_000
    }
}
