package com.aircast.app

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Base64
import com.aircast.core.AccessControl
import com.aircast.core.AccessMode
import com.aircast.core.KnownDevice
import com.aircast.core.TlsIdentity
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID
import kotlin.reflect.KProperty

/** Settings, and the ids and keys that identify this install. */
class Prefs(private val context: Context) {
    private val store = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private inner class Flag(val key: String, val default: Boolean) {
        operator fun getValue(o: Any?, p: KProperty<*>) = store.getBoolean(key, default)
        operator fun setValue(o: Any?, p: KProperty<*>, v: Boolean) = store.edit().putBoolean(key, v).apply()
    }

    private inner class Number(val key: String, val default: Int) {
        operator fun getValue(o: Any?, p: KProperty<*>) = store.getInt(key, default)
        operator fun setValue(o: Any?, p: KProperty<*>, v: Int) = store.edit().putInt(key, v).apply()
    }

    private inner class Text(val key: String, val default: () -> String) {
        operator fun getValue(o: Any?, p: KProperty<*>) = store.getString(key, null)?.ifBlank { null } ?: default()
        operator fun setValue(o: Any?, p: KProperty<*>, v: String) = store.edit().putString(key, v.trim()).apply()
    }

    /** Off by default on phones, which are mostly here to send. */
    var receiving by Flag("receiving", App.isTv)
    var name by Text("name") { defaultName() }
    var showProtocol by Flag("showProtocol", false)
    var airPlay by Flag("airPlay", true)
    var dlna by Flag("dlna", true)
    var webCast by Flag("webCast", true)
    var hevc by Flag("hevc", true)
    var resolution by Number("resolution", 1080)
    var delayMs by Number("delayMs", 100)
    var fill by Flag("fill", false)
    var hardware by Flag("hardware", true)
    var maxScreens by Number("maxScreens", 4)
    var recordHeight by Number("recordHeight", 1080)
    var keepPlaying by Flag("keepPlaying", true)
    var startOnBoot by Flag("startOnBoot", true)
    var background by Flag("background", true)
    var proxy by Text("proxy") { "" }
    var showSpeed by Flag("showSpeed", true)
    var shareSound by Flag("shareSound", true)
    var shareQuality by Number("shareQuality", 1080)

    private fun defaultName(): String {
        val given = runCatching { Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()
        val model = if (Build.MANUFACTURER.equals("Amazon", true)) "Fire TV" else Build.MODEL
        // Amazon reports the model code as the name on some sticks.
        return given?.takeIf { it.isNotBlank() && it != Build.MODEL } ?: model
    }

    /** The name other devices see; names must fit a 63-byte DNS label. */
    fun announcedName(protocol: String): String {
        var n = name + if (showProtocol) " ($protocol)" else ""
        while (n.toByteArray().size > 50) n = n.dropLast(1)
        return n.replace(".local", "").ifBlank { "AirCast" }
    }

    /** Random, so it says nothing about the hardware. Others must not learn it: it unlocks remembered access. */
    val deviceId: String get() = fixed("deviceId") { ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) } }
    val uuid: String get() = fixed("uuid") { UUID.randomUUID().toString() }

    /** Stands in for a MAC address; the "locally administered" bit marks it as made up. */
    val airPlayId: ByteArray
        get() = Base64.decode(fixed("airPlayId") {
            val b = ByteArray(6).also { SecureRandom().nextBytes(it) }
            b[0] = ((b[0].toInt() and 0xFC) or 2).toByte()
            Base64.encodeToString(b, Base64.NO_WRAP)
        }, Base64.NO_WRAP)

    @Synchronized private fun fixed(key: String, make: () -> String): String =
        store.getString(key, null) ?: make().also { store.edit().putString(key, it).commit() }

    @Synchronized fun identity(): TlsIdentity {
        val key = store.getString("tlsKey", null)
        val cert = store.getString("tlsCert", null)
        if (key != null && cert != null) {
            runCatching { return TlsIdentity.load(Base64.decode(key, 0), Base64.decode(cert, 0)) }
        }
        return TlsIdentity.create("AirCast").also {
            store.edit().putString("tlsKey", Base64.encodeToString(it.encodedKey(), Base64.NO_WRAP))
                .putString("tlsCert", Base64.encodeToString(it.encodedCertificate(), Base64.NO_WRAP)).commit()
        }
    }

    fun pinnedCertificate(tv: String): String? = store.getString("tv.$tv", null)
    fun pinCertificate(tv: String, fingerprint: String?) = store.edit().putString("tv.$tv", fingerprint).apply()
    var lastTv by Text("lastTv") { "" }

    var accessMode: AccessMode
        get() = runCatching { AccessMode.valueOf(store.getString("access", null)!!) }.getOrDefault(AccessMode.ASK)
        set(v) = store.edit().putString("access", v.name).apply()

    val accessStore = object : AccessControl.Store {
        override val mode get() = accessMode
        override fun load(): List<KnownDevice> = runCatching {
            val a = JSONArray(store.getString("devices", "[]"))
            (0 until a.length()).map { a.getJSONObject(it) }.map { KnownDevice(it.getString("id"), it.getString("name")) }
        }.getOrDefault(emptyList())

        override fun save(devices: List<KnownDevice>) {
            val a = JSONArray()
            devices.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name)) }
            store.edit().putString("devices", a.toString()).apply()
        }
    }
}

/** The last few connections, for the home screen. */
class History(context: Context) {
    data class Entry(val name: String, val what: String, val at: Long)

    private val store = context.getSharedPreferences("history", Context.MODE_PRIVATE)
    var onChange: (() -> Unit)? = null

    fun entries(): List<Entry> = runCatching {
        val a = JSONArray(store.getString("entries", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Entry(it.getString("n"), it.getString("w"), it.getLong("t")) }
    }.getOrDefault(emptyList())

    @Synchronized fun add(name: String, what: String) {
        val a = JSONArray()
        (listOf(Entry(name, what, System.currentTimeMillis())) + entries()).take(20)
            .forEach { a.put(JSONObject().put("n", it.name).put("w", it.what).put("t", it.at)) }
        store.edit().putString("entries", a.toString()).apply()
        App.ui { onChange?.invoke() }
    }

    fun clear() { store.edit().clear().apply(); App.ui { onChange?.invoke() } }
}
