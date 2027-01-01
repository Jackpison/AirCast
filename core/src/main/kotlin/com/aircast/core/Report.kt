package com.aircast.core

/** A description of what went wrong, to send to somebody who can help. It must not say who or where its owner is. */
object Report {
    class Part(val title: String, val lines: List<String>)

    /** [names] are the names of this device and of those around it. */
    fun write(parts: List<Part>, names: Collection<String>): String = parts.joinToString("\n\n") { p ->
        "== ${p.title}\n" + p.lines.ifEmpty { listOf("nothing") }.joinToString("\n") { clean(it, names) }
    }

    /**
     * Opens GitHub's form with [report] filled in, by the names in .github/ISSUE_TEMPLATE/problem.yml. Nothing is sent
     * before its owner presses the button there. A link has to stay short, so the messages are cut from the front.
     */
    fun issue(report: String, version: String, device: String): String {
        val start = "https://github.com/Jackpison/AirCast/issues/new?template=problem.yml&version=${encode(version)}&screen=${encode(device)}&report="
        val head = report.substringBefore("\n\n== Messages\n")
        val kept = ArrayDeque<String>()
        fun link() = start + encode(head + "\n\n== Messages\n" + kept.joinToString("\n"))
        for (line in report.substringAfter("\n\n== Messages\n", "").lines().asReversed()) {
            kept.addFirst(line)
            if (link().length > LONGEST) { kept.removeFirst(); break }
        }
        return link().take(LONGEST).replace(HALF, "")
    }

    private fun encode(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** GitHub refuses links above about 8000 characters, and the way through its sign-in makes them longer. */
    private const val LONGEST = 4000
    private val HALF = Regex("%[0-9A-F]?$")

    private val LINK = Regex("""\b[a-zA-Z][a-zA-Z0-9+.-]{1,12}://\S+""")
    private val MAIL = Regex("""[\w.+-]+@[\w-]+\.[\w.-]+""")
    private val PIN = Regex("""(?i)\b(pin|code|password|key|token|secret)\b(\W{1,3}|\s+(?:is|was)\s+)[\w+/=-]{4,}""")
    private val MAC = Regex("""(?i)\b[0-9a-f]{2}([:-][0-9a-f]{2}){5}\b""")
    private val IPV6 = Regex("""(?i)(?<![\w:])(?:[0-9a-f:]*::[0-9a-f:]*[0-9a-f]|(?:[0-9a-f]{1,4}:){3,7}[0-9a-f]{1,4})(?![\w:])(%\w+)?""")
    private val IPV4 = Regex("""\b\d{1,3}\.\d{1,3}\.\d{1,3}\.(\d{1,3})\b""")
    private val ID = Regex("""(?i)\b(?=[0-9a-f-]*\d)[0-9a-f]{8}-[0-9a-f-]{20,}\b|\b(?=[0-9a-f]*\d)[0-9a-f]{12,}\b""")

    /** Takes out names, links, codes and addresses. The last number of an address stays, to tell devices apart. */
    fun clean(text: String, names: Collection<String> = emptyList()): String {
        var t = text
        // The longest first, or "Anna" would leave "'s iPhone" behind.
        names.filter { it.trim().length >= 2 }.sortedByDescending { it.length }.forEach { t = t.replace(it.trim(), "(name)", ignoreCase = true) }
        return t.replace(LINK, "(link)").replace(MAIL, "(mail)").replace(PIN, "$1$2(hidden)").replace(MAC, "(device id)")
            .replace(IPV6, "(address)").replace(IPV4, "x.x.x.$1").replace(ID, "(id)")
    }
}
