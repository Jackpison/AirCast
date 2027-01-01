package com.aircast.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.aircast.core.Release
import java.io.File
import java.io.IOException
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/**
 * Finds new versions on GitHub and installs them.
 *
 * A download is offered to Android only if its checksum matches the release, and it is this app, newer,
 * and signed with the same key. Android then checks the signature again and asks the viewer.
 */
object Updater {
    sealed interface State
    data object Idle : State
    data object Checking : State
    data object UpToDate : State
    data class Available(val release: Release) : State
    data class Downloading(val release: Release, val percent: Int) : State
    data object Installing : State
    /** [release] is the update that could not be installed, or null if only the look for one failed. */
    data class Failed(val message: String, val release: Release? = null) : State

    private const val LATEST = "https://api.github.com/repos/Jackpison/AirCast/releases/latest"
    private const val MAX_APK = 100_000_000L
    /** A Fire TV Stick took a minute to check and install an update. */
    private const val SILENCE = 180_000L

    /** Installed apps look for exactly these names on a release, so they must stay. */
    private val kinds = if (BuildConfig.FLAVOR == "tv") Build.SUPPORTED_ABIS.mapNotNull { mapOf("armeabi-v7a" to "TV-arm32", "arm64-v8a" to "TV-arm64", "x86" to "TV-x86", "x86_64" to "TV-x86_64")[it] } + "TV"
        else listOf("Android")

    var state: State = Idle; private set
    var onChanged: (() -> Unit)? = null
    @Volatile private var offered: Release? = null
    /** Android's id for the installation that runs. Word from earlier ones no longer counts. */
    @Volatile private var session = 0
    /** Android's question, until it could be shown. It may come while AirCast is not on the screen. */
    private var question: Intent? = null
    @Volatile private var heard = 0L

    private fun set(s: State) = App.ui { state = s; onChanged?.invoke() }

    /** Looks at most once a day, and only while the app is open. A version already found is looked up again after every start. */
    fun checkDaily() {
        val prefs = App.instance.prefs
        val hour = (System.currentTimeMillis() / 3_600_000).toInt()
        val waiting = Release.isNewer(prefs.updateFound, BuildConfig.VERSION_NAME)
        if (!prefs.updateCheck || (state != Idle && state !is Available) || (hour - prefs.updateCheckedAt < 24 && (state is Available || !waiting))) return
        check(quiet = true)
    }

    fun check(quiet: Boolean = false) {
        if (state is Checking || state is Downloading || state is Installing) return
        if (!quiet) set(Checking)
        App.background {
            val result = try {
                val release = connect(LATEST).run { if (responseCode == 404) null else Release.parse(String(read(1_000_000)), kinds.map { "$it.apk" }) }
                (if (release != null && Release.isNewer(release.version, BuildConfig.VERSION_NAME)) Available(release).also { offered = release } else UpToDate).also {
                    App.instance.prefs.updateCheckedAt = (System.currentTimeMillis() / 3_600_000).toInt()
                    App.instance.prefs.updateFound = (it as? Available)?.release?.version ?: BuildConfig.VERSION_NAME
                }
            } catch (e: IOException) {
                Failed("Could not reach GitHub. Check the internet connection.")
            }
            if (!quiet || result is Available) set(result)
        }
    }

    /** Android asks once per app whether it may install others. */
    fun mayInstall(c: Context) = Build.VERSION.SDK_INT < 26 || c.packageManager.canRequestPackageInstalls()

    fun permissionIntent(c: Context) = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))

    fun install(c: Context, release: Release) {
        if (state is Downloading || state is Installing) return
        val app = c.applicationContext
        offered = release
        question = null
        session.takeIf { it != 0 }?.let { old -> session = 0; runCatching { c.packageManager.packageInstaller.abandonSession(old) } }
        set(Downloading(release, 0))
        App.background {
            val file = File(app.cacheDir, "update.apk")
            try {
                download(release, file)
                verify(app, file)
                set(Installing)
                commit(app, file)
                expect()
            } catch (e: Exception) {
                Log.w("AirCast", "Update failed", e)
                set(Failed(if (e is Refused) e.message!! else "The download failed. Please try again.", release))
            } finally {
                file.delete()
            }
        }
    }

    private class Refused(message: String) : IOException(message)

    private fun connect(url: String) = (URL(url).openConnection() as HttpsURLConnection).apply {
        connectTimeout = 10_000; readTimeout = 20_000
        setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        setRequestProperty("User-Agent", "AirCast")
    }

    private fun HttpsURLConnection.read(limit: Int): ByteArray = inputStream.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); if (out.size() > limit) throw IOException("Too much data") }
        out.toByteArray()
    }

    private fun download(release: Release, file: File) {
        val hash = MessageDigest.getInstance("SHA-256")
        val c = connect(release.url)
        if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
        var total = 0L
        var shown = 0
        c.inputStream.use { input ->
            file.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_APK) throw IOException("Too much data")
                    out.write(buffer, 0, n); hash.update(buffer, 0, n)
                    val percent = if (release.size > 0) (total * 100 / release.size).toInt().coerceAtMost(100) else 0
                    if (percent >= shown + 5 || percent == 100 && shown < 100) { // every step redraws the page
                        shown = percent; set(Downloading(release, percent)) }
                }
            }
        }
        val actual = hash.digest().joinToString("") { "%02x".format(it) }
        if (release.sha256 != null && release.sha256 != actual) throw Refused("The download was damaged, so it was not installed.")
    }

    private fun verify(c: Context, file: File) {
        val pm = c.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val update = pm.getPackageArchiveInfo(file.path, flags) ?: throw Refused("The download is not a valid app, so it was not installed.")
        val own = pm.getPackageInfo(c.packageName, flags)
        if (update.packageName != own.packageName || code(update) <= code(own)) throw Refused("The download is not a newer AirCast, so it was not installed.")
        // Some Android versions cannot read an archive's signers; the system installer checks them in any case.
        val signers = signers(update)
        if (signers.isNotEmpty() && signers != signers(own)) {
            throw Refused("This update is signed with a different key. If you built AirCast yourself, uninstall it and install the release once by hand.")
        }
    }

    @Suppress("DEPRECATION")
    private fun code(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo): Set<String> =
        (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures).orEmpty().map { it.toCharsString() }.toSet()

    private fun commit(c: Context, file: File) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName); setSize(file.length())
        }
        val id = installer.createSession(params)
        session = id
        try {
            installer.openSession(id).use { session ->
                session.openWrite("AirCast.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; session.fsync(out) }
                // The system fills in the result, so this one has to be mutable. It names our own receiver only.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(c, id, Intent(c, Result::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** Allows another try when nothing has been heard for a while. Android does not say when its question was closed unanswered. */
    private fun expect() {
        val now = android.os.SystemClock.elapsedRealtime()
        heard = now
        App.later(SILENCE) { if (state is Installing && heard == now) set(Failed("Android did not finish. Please try again.", offered)) }
    }

    /** Shows Android's question, if it still waits. Android opens nothing for an app that is not on the screen, and does not say so. */
    fun ask() {
        val q = question ?: return
        val on = App.instance.visible ?: return
        question = null
        expect()
        runCatching { on.startActivity(q.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { set(Failed("Android did not open its installer. Please try again.", offered)) }
    }

    /** Hears from Android's installer. Not exported. */
    class Result : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0) != session) return
            when (val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION") val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    question = confirm
                    ask()
                }
                PackageInstaller.STATUS_SUCCESS -> set(UpToDate)
                PackageInstaller.STATUS_FAILURE_ABORTED -> set(offered?.let(::Available) ?: Idle) // not now
                else -> {
                    Log.w("AirCast", "Installer said $status: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    set(Failed(if (status == PackageInstaller.STATUS_FAILURE_STORAGE) "There is not enough free storage for the update." else "Android could not install the update.", offered))
                }
            }
        }
    }
}
