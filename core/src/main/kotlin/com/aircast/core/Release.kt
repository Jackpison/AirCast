package com.aircast.core

import org.json.JSONException
import org.json.JSONObject

/** A published version of AirCast, as GitHub describes it. */
data class Release(val version: String, val url: String, val size: Long, val sha256: String?, val notes: String) {
    /** What changed, without Markdown symbols or the install steps, which are of no use in the app. */
    val changes get() = plain(notes)

    companion object {
        fun plain(notes: String) = notes.lineSequence().takeWhile { it != "---" && !it.startsWith("## Install") }.filterNot { it.startsWith("## What's new") }
            .joinToString("\n") { it.replace(HEADING, "").replace(BULLET, "• ").replace(LINK, "$1").replace("**", "").replace("`", "") }
            .replace(BLANK_LINES, "\n\n").trim()

        /** The headlines of a version: what each point says in bold. What only concerns computers is left out. */
        fun highlights(notes: String): List<String> = LEAD.findAll(notes).map { it.groupValues[1].trim().trimEnd('.', ':') }
            .filterNot { l -> listOf("Windows", "Linux", "Mac", "Raspberry").any(l::startsWith) }.toList()

        private val LEAD = Regex("""^[-*] \*\*(.+?)\*\*""", RegexOption.MULTILINE)
        private val HEADING = Regex("^#+ +")
        private val BULLET = Regex("^ *[-*] +")
        private val LINK = Regex("""\[([^\]]*)]\([^)]*\)""")
        private val BLANK_LINES = Regex("\n{3,}")

        /**
         * Reads GitHub's "latest release" answer. Null when it has no file that we would trust to download.
         * [files] are the ones that suit this device, the best first, such as "TV-arm32.apk" for AirCast-0.2.2-TV-arm32.apk.
         */
        fun parse(json: String, files: List<String>): Release? = try {
            val o = JSONObject(json)
            val version = o.getString("tag_name").removePrefix("v")
            val assets = o.getJSONArray("assets")
            val offered = (0 until assets.length()).map { assets.getJSONObject(it) }.associateBy { it.optString("name") }
            val file = files.firstNotNullOfOrNull { offered["AirCast-$version-$it"] }
            val url = file?.optString("browser_download_url").orEmpty()
            if (file == null || o.optBoolean("draft") || !url.startsWith("https://github.com/Jackpison/AirCast/releases/download/")) null
            else Release(version, url, file.optLong("size"),
                file.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(), o.optString("body").trim())
        } catch (e: JSONException) { null }

        /** Only the version, for computers whose owner installs it by hand. */
        fun version(json: String): String? = try {
            JSONObject(json).takeUnless { it.optBoolean("draft") }?.getString("tag_name")?.removePrefix("v")?.takeIf { numbers(it) != null }
        } catch (e: JSONException) { null }

        /** Compares versions such as 0.2.0 and 0.10.1 number by number. */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = numbers(candidate) ?: return false
            val b = numbers(current) ?: return false
            for (i in 0 until maxOf(a.size, b.size)) {
                val d = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
                if (d != 0) return d > 0
            }
            return false
        }

        private fun numbers(v: String): List<Int>? =
            v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
    }
}
