package com.aircast.desktop

import java.util.concurrent.TimeUnit

/** What differs between Windows, macOS and Linux. */
object Computer {
    enum class Kind { WINDOWS, MAC, LINUX }

    val kind = System.getProperty("os.name").lowercase().let { when { it.startsWith("win") -> Kind.WINDOWS; it.startsWith("mac") -> Kind.MAC; else -> Kind.LINUX } }

    /** Small computers such as the Raspberry Pi: Linux on an ARM processor. */
    val isSmall = kind == Kind.LINUX && System.getProperty("os.arch") == "aarch64"

    val version: String = javaClass.getResource("/version.txt")?.readText()?.trim() ?: "0.0.0"

    fun openLink(url: String) = run(when (kind) {
        Kind.WINDOWS -> listOf("rundll32", "url.dll,FileProtocolHandler", url); Kind.MAC -> listOf("open", url); Kind.LINUX -> listOf("xdg-open", url)
    })

    fun openFolder(f: java.io.File) {
        f.mkdirs()
        run(listOf(when (kind) { Kind.WINDOWS -> "explorer"; Kind.MAC -> "open"; Kind.LINUX -> "xdg-open" }, f.path))
    }

    private fun run(command: List<String>): Process? = runCatching {
        ProcessBuilder(command).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }.getOrNull()

    private var awake: Process? = null

    /** Keeps the display on while something is showing. */
    fun keepAwake(on: Boolean) {
        val p = awake
        if (on == (p != null)) return
        if (!on) { p!!.destroy(); awake = null; return }
        val me = ProcessHandle.current().pid().toString()
        awake = when (kind) {
            Kind.MAC -> run(listOf("caffeinate", "-d", "-w", me))
            Kind.LINUX -> run(listOf("systemd-inhibit", "--what=idle", "--who=AirCast", "--why=Showing a screen", "tail", "--pid=$me", "-f", "/dev/null"))
            // ES_CONTINUOUS | ES_DISPLAY_REQUIRED, held by a helper that ends with this program.
            Kind.WINDOWS -> run(listOf("powershell", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command",
                "\$t = Add-Type -MemberDefinition '[DllImport(\"kernel32.dll\")] public static extern uint SetThreadExecutionState(uint f);' -Name P -Namespace A -PassThru; " +
                    "[void]\$t::SetThreadExecutionState(2147483650); Wait-Process -Id $me"))
        }
        awake?.let { runCatching { it.waitFor(1, TimeUnit.MILLISECONDS) } }
    }
}
