package com.aircast.app.send

import com.aircast.app.App
import com.aircast.core.Finder
import java.net.InetAddress

/** An AirCast TV found on the network, or typed in by address. */
data class Tv(val id: String, val name: String, val host: String, val port: Int) {
    /** What somebody typed, with or without the port that the TV shows behind it. */
    class Address(val host: String, val port: Int?)

    companion object {
        private fun of(r: Finder.Receiver) = Tv(r.id.ifEmpty { r.host }, r.name, r.host, r.port)

        /** Blocks for a few seconds, reporting TVs as they are found. Returns how many devices of any kind answered. */
        fun search(local: InetAddress?, found: (Tv) -> Unit): Int = Finder.search(local, App.instance.prefs.lastTv) { r ->
            if (r.id != App.instance.prefs.uuid) found(of(r)) // not this device
        }

        fun typed(text: String): Address? {
            val plain = text.trim().removePrefix("https://").removePrefix("http://").substringBefore('/')
            val host = plain.substringBefore(':')
            val port = if (':' in plain) plain.substringAfter(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return null else null
            val valid = host.split('.').let { p -> p.size == 4 && p.all { (it.toIntOrNull() ?: -1) in 0..255 } }
            return if (valid) Address(host, port) else null
        }

        /** The TV at an address, or null. Blocks for some seconds at most. */
        fun at(a: Address): Tv? = Finder.at(a.host, a.port)?.let(::of)
    }
}
