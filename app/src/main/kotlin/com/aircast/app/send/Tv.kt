package com.aircast.app.send

import com.aircast.app.App
import com.aircast.core.Cast
import com.aircast.core.Finder
import java.net.InetAddress

/** An AirCast TV found on the network, or typed in by address. */
data class Tv(val id: String, val name: String, val host: String, val port: Int) {
    companion object {
        /** Blocks for a few seconds, reporting TVs as they are found. */
        fun search(local: InetAddress?, found: (Tv) -> Unit) = Finder.search(local) { r ->
            if (r.id != App.instance.prefs.uuid) found(Tv(r.id.ifEmpty { r.host }, r.name, r.host, r.port)) // not this device
        }

        fun typed(address: String): Tv? {
            val host = address.trim().removePrefix("https://").removePrefix("http://").substringBefore('/').substringBefore(':')
            val valid = host.split('.').let { p -> p.size == 4 && p.all { (it.toIntOrNull() ?: -1) in 0..255 } }
            return if (valid) Tv(host, host, host, Cast.PORT) else null
        }
    }
}
