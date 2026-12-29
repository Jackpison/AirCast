package com.aircast.app

import android.net.Uri
import com.aircast.app.media.Recordings
import com.aircast.app.media.Subtitles
import com.aircast.core.HttpRequest
import com.aircast.core.HttpResponse
import java.io.File
import java.security.SecureRandom

/** Unlocks file transfer in the browser while the matching screen is open on the TV. */
object ShareCode {
    var code: String? = null; private set
    private var wrong = 0

    @Synchronized fun open(): String = "%06d".format(SecureRandom().nextInt(1_000_000)).also { code = it; wrong = 0 }
    @Synchronized fun close() { code = null }
    @Synchronized fun check(entered: String?): Boolean {
        if (code == null) return false
        if (entered == code) return true
        if (++wrong >= 10) code = null
        return false
    }
}

/** The pages a browser sees: screen sharing, recordings and subtitles. */
class WebPages(private val app: App) {
    /** http://: only explains where to go, because browsers allow screen capture on secure pages only. */
    fun plain(r: HttpRequest, securePort: Int?): HttpResponse = when {
        r.path == "/style.css" || r.path == "/mark.svg" -> asset(r.path)
        r.path != "/" -> HttpResponse.text(404, "Not found")
        securePort == null -> HttpResponse.text(200, "Browser sharing is switched off in AirCast's settings.")
        else -> page("welcome.html", "TV" to app.prefs.name, "SECURE" to "https://${r.local.hostAddress}:$securePort/")
    }

    fun secure(r: HttpRequest): HttpResponse = when (r.path) {
        "/" -> page("cast.html", "TV" to app.prefs.name)
        "/files" -> files(r)
        "/subtitles" -> if (r.method == "POST") upload(r) else HttpResponse.redirect("/files")
        "/recording" -> recording(r)
        "/style.css", "/mark.svg", "/cast.js", "/sound.js", "/files.js" -> asset(r.path)
        else -> HttpResponse.text(404, "Not found")
    }

    private fun load(name: String) = app.assets.open("web/$name").use { it.readBytes() }

    private fun asset(path: String) = HttpResponse(type = when (path.substringAfterLast('.')) {
        "css" -> "text/css; charset=utf-8"; "js" -> "text/javascript; charset=utf-8"; else -> "image/svg+xml"
    }, body = load(path.drop(1)), headers = mapOf("Cache-Control" to "no-cache"))

    private fun page(name: String, vararg values: Pair<String, String>, raw: Map<String, String> = emptyMap()): HttpResponse {
        var html = String(load(name))
        values.forEach { (k, v) -> html = html.replace("{{$k}}", escape(v)) }
        raw.forEach { (k, v) -> html = html.replace("{{$k}}", v) }
        return HttpResponse(type = "text/html; charset=utf-8", body = html.toByteArray(), headers = mapOf(
            "Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer", "X-Frame-Options" to "DENY",
            "Content-Security-Policy" to "default-src 'self'; connect-src 'self' wss:; style-src 'self'; frame-ancestors 'none'"))
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun files(r: HttpRequest): HttpResponse {
        val code = r.query["code"]
        if (code == null || !ShareCode.check(code)) {
            return page("code.html", "TV" to app.prefs.name, "NOTE" to if (code == null) "" else "That code did not match. Check the TV and try again.")
        }
        val rows = Recordings.list().joinToString("") {
            "<li><a href=\"/recording?code=$code&amp;name=${Uri.encode(it.name)}\">${escape(it.nameWithoutExtension)}</a><span>${size(it.length())}</span></li>"
        }.ifEmpty { "<li>No recordings yet.</li>" }
        return page("files.html", "TV" to app.prefs.name, "CODE" to code, raw = mapOf("ROWS" to rows))
    }

    private fun size(bytes: Long) = if (bytes > 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "%.1f MB".format(bytes / 1e6)

    private fun recording(r: HttpRequest): HttpResponse {
        if (!ShareCode.check(r.query["code"])) return HttpResponse.redirect("/files")
        // Look the name up in the list rather than building a path from it.
        val file: File = Recordings.list().firstOrNull { it.name == r.query["name"] } ?: return HttpResponse.text(404, "Not found")
        return HttpResponse(type = "video/mp4", stream = file.inputStream(), length = file.length(), headers = mapOf(
            "Content-Disposition" to "attachment; filename*=UTF-8''${Uri.encode(file.name)}"))
    }

    private fun upload(r: HttpRequest): HttpResponse {
        if (!r.isSameOrigin || !ShareCode.check(r.header("x-code"))) return HttpResponse.text(403, "Wrong code")
        val problem = Subtitles.save(Uri.decode(r.header("x-name") ?: ""), r.body)
        return if (problem == null) HttpResponse.text(200, "Saved") else HttpResponse.text(400, problem)
    }
}
