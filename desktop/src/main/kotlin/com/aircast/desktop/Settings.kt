package com.aircast.desktop

import com.aircast.core.AccessControl
import com.aircast.core.AccessMode
import com.aircast.core.KnownDevice
import com.aircast.core.TlsIdentity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE
import java.nio.file.attribute.PosixFilePermission.OWNER_READ
import java.nio.file.attribute.PosixFilePermission.OWNER_WRITE
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/** Everything that is remembered between starts, in one small file that only this user can read. */
class Settings(private val folder: File = defaultFolder()) : AccessControl.Store {
    private val file = File(folder, "settings.json")
    private val o: JSONObject

    init {
        folder.mkdirs()
        runCatching { Files.setPosixFilePermissions(folder.toPath(), setOf(OWNER_READ, OWNER_WRITE, OWNER_EXECUTE)) }
        o = runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }
    }

    val airPlayKey get() = File(folder, "airplay.pem")

    var name: String
        get() = o.optString("name").ifBlank { computerName() }
        set(v) = put("name", AccessControl.cleanName(v))
    override val mode get() = runCatching { AccessMode.valueOf(o.optString("access")) }.getOrDefault(AccessMode.ASK)
    fun setMode(m: AccessMode) = put("access", m.name)
    var resolution: Int
        get() = o.optInt("resolution", 0)
        set(v) = put("resolution", v)
    /** Pictures a second that other devices are asked to send. */
    var fps: Int
        get() = if (o.optInt("fps", 60) == 30) 30 else 60
        set(v) = put("fps", v)
    var delayMs: Int
        get() = o.optInt("delay", 100)
        set(v) = put("delay", v)
    var fullScreen: Boolean
        get() = o.optBoolean("fullScreen", true)
        set(v) = put("fullScreen", v)
    var fill: Boolean
        get() = o.optBoolean("fill", false)
        set(v) = put("fill", v)
    var updates: Boolean
        get() = o.optBoolean("updates", true)
        set(v) = put("updates", v)

    val uuid: String get() = o.optString("uuid").ifEmpty { UUID.randomUUID().toString().also { put("uuid", it) } }

    /** Looks like a network card's address, but is made up, so that nothing about this computer is given away. */
    val airPlayId: ByteArray
        get() = Base64.getDecoder().decode(o.optString("airPlayId").ifEmpty {
            val id = ByteArray(6).also(SecureRandom()::nextBytes)
            id[0] = ((id[0].toInt() and 0xFC) or 0x02).toByte()
            Base64.getEncoder().encodeToString(id).also { put("airPlayId", it) }
        })

    fun identity(): TlsIdentity {
        val d = Base64.getDecoder()
        runCatching { return TlsIdentity.load(d.decode(o.getString("tlsKey")), d.decode(o.getString("tlsCertificate"))) }
        return TlsIdentity.create("AirCast").also {
            val e = Base64.getEncoder()
            put("tlsKey", e.encodeToString(it.encodedKey())); put("tlsCertificate", e.encodeToString(it.encodedCertificate()))
        }
    }

    @Synchronized override fun load(): List<KnownDevice> = o.optJSONArray("devices")?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { KnownDevice(it.getString("id"), it.getString("name")) }
    } ?: emptyList()

    override fun save(devices: List<KnownDevice>) =
        put("devices", JSONArray(devices.map { JSONObject().put("id", it.id).put("name", it.name) }))

    @Synchronized private fun put(key: String, value: Any) {
        o.put(key, value)
        // Written beside the old file and swapped in, so a crash cannot leave half a file behind.
        val next = File(folder, "settings.json.new")
        next.writeText(o.toString(1))
        runCatching { Files.setPosixFilePermissions(next.toPath(), setOf(OWNER_READ, OWNER_WRITE)) } // Windows protects the folder instead
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    companion object {
        private fun computerName() = runCatching { InetAddress.getLocalHost().hostName }.getOrNull()?.substringBefore('.')?.takeIf { it.isNotBlank() && it != "localhost" } ?: "AirCast"

        /** The portable Windows version has a folder "Data" next to the program (desktop/windows/make-setup.ps1). */
        fun portableFolder(): File? = System.getProperty("jpackage.app-path")?.let { File(File(it).parentFile, "Data") }
            ?.takeIf { f -> Computer.kind == Computer.Kind.WINDOWS && f.isDirectory && runCatching { File.createTempFile("test", null, f).delete() }.getOrDefault(false) }

        fun defaultFolder(): File {
            portableFolder()?.let { return it }
            val home = System.getProperty("user.home")
            return when (Computer.kind) {
                Computer.Kind.WINDOWS -> File(System.getenv("APPDATA") ?: "$home/AppData/Roaming", "AirCast")
                Computer.Kind.MAC -> File(home, "Library/Application Support/AirCast")
                Computer.Kind.LINUX -> File(System.getenv("XDG_CONFIG_HOME") ?: "$home/.config", "aircast")
            }
        }
    }
}
