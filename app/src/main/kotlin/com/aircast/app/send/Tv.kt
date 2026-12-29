package com.aircast.app.send

import android.net.Uri
import com.aircast.app.App
import com.aircast.core.Cast
import com.aircast.core.Ssdp
import java.net.InetAddress
import java.net.URI

/** An AirCast TV found on the network, or typed in by address. */
data class Tv(val id: String, val name: String, val host: String, val port: Int) {
    companion object {
        /** Blocks for a few seconds, reporting TVs as they answer. */
        fun search(local: InetAddress?, seconds: Int = 4, found: (Tv) -> Unit) = Ssdp.search(Ssdp.AIRCAST_TYPE, local, seconds) { f ->
            val uri = runCatching { URI(f.location) }.getOrNull() ?: return@search
            val id = f.headers["x-aircast-id"] ?: return@search
            if (id == App.instance.prefs.uuid) return@search // this device
            found(Tv(id, Uri.decode(f.headers["x-aircast-name"] ?: "AirCast"), f.address.hostAddress!!, uri.port))
        }

        fun typed(address: String): Tv? {
            val host = address.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
            val valid = host.split('.').let { p -> p.size == 4 && p.all { (it.toIntOrNull() ?: -1) in 0..255 } }
            return if (valid) Tv(host, host, host, Cast.PORT) else null
        }
    }
}
