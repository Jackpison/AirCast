package com.aircast.core

import java.io.File
import java.io.FileNotFoundException
import java.net.URLEncoder

/** The pages a browser sees: screen sharing, recordings and subtitles. */
class WebPages(private val name: () -> String, private val files: Files? = null, private val id: String? = null) {
    /** What the file page may touch, while its code is valid. */
    interface Files {
        fun check(code: String?): Boolean
        fun recordings(): List<File>
        /** Returns what is wrong, or null when it was saved. */
        fun saveSubtitle(name: String, data: ByteArray): String?
        /** What to send to somebody who helps. */
        fun report(): Problem
        /** Whether [key] is the one in the link that the TV shows beside its report. It opens the report and nothing else. */
        fun opensReport(key: String): Boolean = false
    }

    class Problem(val text: String, val version: String, val device: String)

    /** http://: only explains where to go, because browsers allow screen capture on secure pages only.
     *  The problem report is here too, without a warning about the certificate: it holds nothing private. */
    fun plain(r: HttpRequest, securePort: Int?): HttpResponse = when {
        r.path == "/style.css" || r.path == "/mark.svg" || r.path == "/icon.svg" || r.path == "/report.js" -> asset(r.path)
        r.path.startsWith(REPORT) && files?.opensReport(r.path.removePrefix(REPORT)) == true -> report(files.report())
        r.path.startsWith(REPORT) -> HttpResponse.text(404, "This link has ended. Open Help, then “Something is not working” on the TV, and scan the new code.")
        r.path != "/" -> HttpResponse.text(404, "Not found")
        securePort == null -> HttpResponse.text(200, "Browser sharing is switched off in AirCast's settings.")
        else -> page("welcome.html", "TV" to name(), "SECURE" to "https://${r.local.hostAddress}:$securePort/", raw = mapOf("APP" to appLink(r)), headers = id?.let { mapOf(ID_HEADER to it) }.orEmpty())
    }

    /** On an Android phone: opens the AirCast app at this device, or the download when there is no app. */
    private fun appLink(r: HttpRequest): String {
        if ("Android" !in r.header("user-agent").orEmpty()) return ""
        val here = r.header("host")?.takeIf { ADDRESS.matches(it) } ?: return "" // it comes from outside, and ends up in the page
        return "<section><a class=\"button\" href=\"intent://$here/#Intent;scheme=$APP_SCHEME;package=$APP;" +
            "S.browser_fallback_url=${encode(DOWNLOAD)};end\">Open the AirCast app</a><p>The app shares more smoothly than the browser. Without it, this opens the download.</p></section>"
    }

    fun secure(r: HttpRequest): HttpResponse = when (r.path) {
        "/" -> page("cast.html", "TV" to name())
        "/style.css", "/mark.svg", "/icon.svg", "/cast.js", "/sound.js", "/files.js", "/report.js" -> asset(r.path)
        else -> files?.let { shared(r, it) } ?: HttpResponse.text(404, "Not found")
    }

    private fun shared(r: HttpRequest, files: Files): HttpResponse? = when (r.path) {
        "/files" -> list(r, files)
        "/subtitles" -> if (r.method == "POST") upload(r, files) else HttpResponse.redirect("/files")
        "/recording" -> recording(r, files)
        "/report" -> if (files.check(r.query["code"])) report(files.report()) else HttpResponse.redirect("/files")
        else -> null
    }

    private fun report(p: Problem) = page("report.html", "VERSION" to p.version, "DEVICE" to p.device, "ISSUE" to Report.issue(p.text, p.version, p.device), "REPORT" to p.text)

    private fun load(name: String) = (javaClass.getResourceAsStream("/web/$name") ?: throw FileNotFoundException(name)).use { it.readBytes() }

    private fun asset(path: String) = HttpResponse(type = when (path.substringAfterLast('.')) {
        "css" -> "text/css; charset=utf-8"; "js" -> "text/javascript; charset=utf-8"; else -> "image/svg+xml"
    }, body = load(path.drop(1)), headers = mapOf("Cache-Control" to "no-cache"))

    private fun page(name: String, vararg values: Pair<String, String>, raw: Map<String, String> = emptyMap(), headers: Map<String, String> = emptyMap()): HttpResponse {
        var html = String(load(name))
        values.forEach { (k, v) -> html = html.replace("{{$k}}", escape(v)) }
        raw.forEach { (k, v) -> html = html.replace("{{$k}}", v) }
        if (files == null) html = html.replace(FILE_LINKS, "")
        return HttpResponse(type = "text/html; charset=utf-8", body = html.toByteArray(), headers = mapOf(
            "Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer", "X-Frame-Options" to "DENY",
            "Content-Security-Policy" to "default-src 'self'; connect-src 'self' wss:; style-src 'self'; frame-ancestors 'none'") + headers)
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun list(r: HttpRequest, files: Files): HttpResponse {
        val code = r.query["code"]
        if (code == null || !files.check(code)) {
            return page("code.html", "TV" to name(), "NOTE" to if (code == null) "" else "That code did not match. Check the TV and try again.")
        }
        val rows = files.recordings().joinToString("") {
            "<li><a href=\"/recording?code=$code&amp;name=${encode(it.name)}\">${escape(it.nameWithoutExtension)}</a><span>${size(it.length())}</span></li>"
        }.ifEmpty { "<li>No recordings yet.</li>" }
        return page("files.html", "TV" to name(), "CODE" to code, raw = mapOf("ROWS" to rows))
    }

    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun size(bytes: Long) = if (bytes > 1_000_000_000) "%.1f GB".format(bytes / 1e9) else "%.1f MB".format(bytes / 1e6)

    private fun recording(r: HttpRequest, files: Files): HttpResponse {
        if (!files.check(r.query["code"])) return HttpResponse.redirect("/files")
        // Look the name up in the list rather than building a path from it.
        val file: File = files.recordings().firstOrNull { it.name == r.query["name"] } ?: return HttpResponse.text(404, "Not found")
        return HttpResponse(type = "video/mp4", stream = file.inputStream(), length = file.length(), headers = mapOf(
            "Content-Disposition" to "attachment; filename*=UTF-8''${encode(file.name)}"))
    }

    private fun upload(r: HttpRequest, files: Files): HttpResponse {
        if (!r.isSameOrigin || !files.check(r.header("x-code"))) return HttpResponse.text(403, "Wrong code")
        val problem = files.saveSubtitle(HttpServer.decode(r.header("x-name") ?: ""), r.body)
        return if (problem == null) HttpResponse.text(200, "Saved") else HttpResponse.text(400, problem)
    }

    companion object {
        /** Tells a searching phone which device this is. */
        const val ID_HEADER = "X-AirCast-Id"

        /** Where the TV's problem report is, followed by its key. */
        const val REPORT = "/r/"

        /** How the page opens the phone app: see src/phone/AndroidManifest.xml. */
        const val APP_SCHEME = "aircast"
        private const val APP = "io.github.jackpison.aircast" // applicationId in app/build.gradle.kts
        private const val DOWNLOAD = "https://jackpison.github.io/AirCast/#download"
        private val ADDRESS = Regex("""\d{1,3}(\.\d{1,3}){3}(:\d{1,5})?""")

        /** Links that only make sense where there are files to share. */
        private val FILE_LINKS = Regex("<!--files-->.*?<!--/files-->", RegexOption.DOT_MATCHES_ALL)
    }
}
