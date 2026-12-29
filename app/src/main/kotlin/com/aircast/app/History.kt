package com.aircast.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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
