package com.aircast.core

import java.io.File
import java.io.FileOutputStream

/**
 * Serves the web sender without a TV and saves what arrives, for web-test/cast.test.js.
 * Arguments: folder with the pages, folder for the output, access mode.
 */
fun main(args: Array<String>) {
    val (pages, out, mode) = args
    val store = object : AccessControl.Store {
        override val mode = AccessMode.valueOf(mode)
        private var known = emptyList<KnownDevice>()
        override fun load() = known
        override fun save(devices: List<KnownDevice>) { known = devices }
    }
    val access = AccessControl(store)
    access.onPin = { if (it != null) println("PIN $it") }
    val receiver = CastReceiver(access, fps = { if (mode == "PIN") 15 else 60 }) { session ->
        println("OPEN ${session.name}")
        val video = FileOutputStream(File(out, "video.bin"))
        val sound = FileOutputStream(File(out, "sound.pcm"))
        var last = 0L
        object : CastSink {
            override fun onVideoFormat(format: Cast.VideoFormat) = println("VIDEO ${format.codec} ${format.width} ${format.height}")
            override fun onAudioFormat(format: Cast.AudioFormat) = println("AUDIO ${format.rate} ${format.channels}")
            override fun onVideo(ptsUs: Long, key: Boolean, data: ByteArray) {
                // Length-prefixed, so that the test can rebuild either codec.
                video.write(java.nio.ByteBuffer.allocate(13).putInt(data.size).putLong(ptsUs).put(if (key) 1 else 0).array()); video.write(data)
                println("FRAME $key ${data.size} ${if (ptsUs > last) "ok" else "BACKWARDS"}"); last = ptsUs
            }
            override fun onAudio(ptsUs: Long, pcm: ByteArray) = sound.write(pcm)
            override fun onEnd() { video.close(); sound.close(); println("END") }
        }.also { Thread { Thread.sleep(2500); session.requestKeyFrame(); println("ASKED"); if (mode == "OPEN") { Thread.sleep(3000); session.end("Stopped on the TV") } }.start() }
    }
    val types = mapOf("css" to "text/css", "js" to "text/javascript", "svg" to "image/svg+xml", "html" to "text/html; charset=utf-8")
    val server = HttpServer(0, TlsIdentity.create("AirCast").serverContext(), onWebSocket = { r, ws -> if (r.path == Cast.PATH) receiver.serve(ws) }) { r ->
        val f = File(pages, if (r.path == "/") "cast.html" else File(r.path).name)
        if (!f.isFile) HttpResponse.text(404, "Not found")
        else HttpResponse(type = types[f.extension]!!, body = f.readText().replace("{{TV}}", "Living room").toByteArray(), headers = mapOf(
            "Content-Security-Policy" to "default-src 'self'; connect-src 'self' wss:; style-src 'self'; frame-ancestors 'none'"))
    }
    println("PORT ${server.port}")
    Thread.currentThread().join()
}
