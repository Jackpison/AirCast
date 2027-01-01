package com.aircast.desktop

import com.aircast.core.Release
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Finds newer versions, and on Windows installs them: it downloads the same file that a person would, compares it with
 * the checksum on GitHub, and hands over to a small script, because no program can replace itself while it runs.
 * On other systems the owner installs a new version.
 */
class Updater(private val settings: Settings, private val ui: Interface, private val close: () -> Unit) {
    private var release: Release? = null
    private var ready: File? = null
    private var busy = false

    fun start() = background("AirCast-updates") {
        discard(folder())
        while (true) {
            if (settings.updates) runCatching { look() }
            Thread.sleep(24 * 3_600_000L)
        }
    }

    private fun look() {
        val json = open(LATEST).use { String(it.readNBytes(1_000_000)) }
        val version = Release.version(json)?.takeIf { Release.isNewer(it, Computer.version) } ?: return
        synchronized(this) { if (!busy && ready == null) release = way?.let { Release.parse(json, listOf(it.file)) }?.takeIf { it.sha256 != null } }
        if (release != null && ui.updateStep == null) ui.updateStep = "Install and restart"
        ui.update = version
    }

    /** The owner chose the update. */
    fun press() {
        val r: Release
        synchronized(this) {
            if (busy) return
            r = release ?: run { Computer.openLink(Interface.DOWNLOADS); return }
            busy = true
        }
        background("AirCast-update") {
            try {
                val file = ready ?: File(folder(), way!!.file).also { f ->
                    folder().mkdirs()
                    ui.updateStep = "Downloading…"
                    open(r.url).use { input -> fetch(input, f, r) { ui.updateStep = "Downloading, $it%" } }
                    ready = f
                }
                // Whoever shares a screen right now should not lose it without warning.
                if (ui.showing && ui.updateStep != FINISH) { ui.updateStep = FINISH; return@background }
                ui.updateStep = "Restarting…"
                install(file)
                close()
            } catch (e: Exception) {
                System.err.println("AirCast: the update failed: $e")
                ready = null
                discard(folder())
                ui.updateStep = "Try again"
                ui.say(if (e is Refused) e.message!! else "The update did not work. Check the internet connection, or download it from the website.")
            } finally { synchronized(this) { busy = false } }
        }
    }

    class Refused(message: String) : IOException(message)

    /** How this copy came to the computer, and so which file replaces it. */
    enum class Way(val file: String) { INSTALLER("Windows-setup.exe"), PORTABLE("Windows-portable.zip") }

    companion object {
        private const val LATEST = "https://api.github.com/repos/Jackpison/AirCast/releases/latest"
        private const val FINISH = "Restart to finish"
        private const val MOST = 1_000_000_000L

        private val program: File? get() = System.getProperty("jpackage.app-path")?.let(::File)?.takeIf { Computer.kind == Computer.Kind.WINDOWS }

        val way: Way? get() = program?.let { exe ->
            when {
                Settings.portableFolder() != null -> Way.PORTABLE
                File(exe.parentFile, "unins000.exe").isFile -> Way.INSTALLER
                else -> null // somebody built or copied it
            }
        }

        private fun folder() = File(Settings.defaultFolder(), "update")
        private fun discard(f: File) { runCatching { f.deleteRecursively() } }
        private fun background(name: String, work: () -> Unit) { Thread(work, name).apply { isDaemon = true }.start() }

        private fun open(url: String): InputStream {
            val c = URI(url).toURL().openConnection() as HttpURLConnection
            c.connectTimeout = 10_000; c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "AirCast")
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
            return c.inputStream
        }

        /** Saves [input] as [file], and keeps it only if it is exactly what [release] promises. */
        fun fetch(input: InputStream, file: File, release: Release, progress: (Int) -> Unit) {
            val hash = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var shown = -1
            file.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MOST) throw Refused("The download is too large, so it was not installed.")
                    out.write(buffer, 0, n); hash.update(buffer, 0, n)
                    val percent = if (release.size > 0) (total * 100 / release.size).toInt().coerceAtMost(100) else 0
                    if (percent != shown) { shown = percent; progress(percent) }
                }
            }
            if (release.sha256 == null || hash.digest().joinToString("") { "%02x".format(it) } != release.sha256) {
                file.delete()
                throw Refused("The download was damaged, so it was not installed.")
            }
        }

        /** Unpacks the portable version, which is one folder, into [target]. Its empty folder for settings stays out. */
        fun unpack(zip: File, target: File) {
            val root = target.canonicalFile
            var total = 0L
            ZipInputStream(zip.inputStream().buffered()).use { z ->
                while (true) {
                    val entry = z.nextEntry ?: break
                    val path = entry.name.replace('\\', '/').substringAfter('/', "")
                    if (path.isEmpty() || path == "Data" || path.startsWith("Data/")) continue
                    val f = File(root, path).canonicalFile
                    if (!f.toPath().startsWith(root.toPath())) throw Refused("The download is not a valid AirCast, so it was not installed.")
                    if (path.endsWith("/")) { f.mkdirs(); continue }
                    f.parentFile.mkdirs()
                    f.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) { val n = z.read(buffer); if (n < 0) break; total += n; if (total > MOST) throw Refused("The download is too large, so it was not installed."); out.write(buffer, 0, n) }
                    }
                }
            }
            if (listOf("AirCast.exe", "app", "runtime").any { !File(root, it).exists() }) throw Refused("The download is not a valid AirCast, so it was not installed.")
        }

        /** Starts the script that waits for this program to end, replaces it with [file], and opens it again. */
        fun install(file: File) {
            val exe = program ?: throw IOException("Only the Windows version can do this")
            val script: String
            val from: File
            if (way == Way.PORTABLE) {
                from = File(folder(), "new")
                discard(from)
                unpack(file, from)
                script = REPLACE
            } else { from = file; script = SETUP }
            ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", WAIT + script).apply {
                directory(File(System.getProperty("java.io.tmpdir"))) // not in the folder that is about to change
                environment().keys.filter { it.startsWith("_JPACKAGE", true) }.forEach { environment().remove(it) } // would confuse the new program
                environment() += mapOf("AIRCAST_EXE" to exe.path, "AIRCAST_FROM" to from.path, "AIRCAST_OLD" to File(folder(), "old").path, "AIRCAST_PID" to ProcessHandle.current().pid().toString(),
                    "AIRCAST_FOR" to if (File(System.getenv("LOCALAPPDATA") ?: "?").let { exe.toPath().startsWith(it.toPath()) } || exe.parentFile.canCreate()) "/CURRENTUSER" else "/ALLUSERS")
                redirectOutput(ProcessBuilder.Redirect.DISCARD); redirectError(ProcessBuilder.Redirect.DISCARD)
            }.start()
        }

        private fun File.canCreate() = runCatching { File.createTempFile("aircast", null, this).delete() }.getOrDefault(false)

        // Single quotes only: Windows would take double ones out of a command line.
        private const val WAIT = """
            ${'$'}exe = ${'$'}env:AIRCAST_EXE; ${'$'}here = Split-Path ${'$'}exe
            Wait-Process -Id ${'$'}env:AIRCAST_PID -Timeout 30 -ErrorAction SilentlyContinue
            for (${'$'}i = 0; ${'$'}i -lt 60 -and (Get-Process AirCast -ErrorAction SilentlyContinue | Where-Object { ${'$'}_.Path -eq ${'$'}exe }); ${'$'}i++) { Start-Sleep -Milliseconds 500 }
            """
        /** Shows only the progress bar. Windows asks for permission if AirCast was installed for everyone. */
        private const val SETUP = """
            try { Start-Process ${'$'}env:AIRCAST_FROM -ArgumentList '/SILENT', '/SUPPRESSMSGBOXES', '/NORESTART', ${'$'}env:AIRCAST_FOR -Wait } catch { }
            Start-Process ${'$'}exe
            """
        /** Puts the old version aside first, and back if anything goes wrong. */
        private const val REPLACE = """
            ${'$'}old = ${'$'}env:AIRCAST_OLD; ${'$'}done = @()
            New-Item -ItemType Directory -Force ${'$'}old | Out-Null
            try {
              foreach (${'$'}n in (Get-ChildItem -Force ${'$'}env:AIRCAST_FROM).Name) {
                if (Test-Path (Join-Path ${'$'}here ${'$'}n)) { Move-Item (Join-Path ${'$'}here ${'$'}n) ${'$'}old -ErrorAction Stop }
                ${'$'}done += ${'$'}n
                Move-Item (Join-Path ${'$'}env:AIRCAST_FROM ${'$'}n) ${'$'}here -ErrorAction Stop
              }
            } catch {
              foreach (${'$'}n in ${'$'}done) {
                Remove-Item -Recurse -Force (Join-Path ${'$'}here ${'$'}n) -ErrorAction SilentlyContinue
                if (Test-Path (Join-Path ${'$'}old ${'$'}n)) { Move-Item (Join-Path ${'$'}old ${'$'}n) ${'$'}here }
              }
            }
            Start-Process ${'$'}exe
            """
    }
}
