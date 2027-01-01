package com.aircast.app.send

import com.aircast.app.App
import com.aircast.core.Finder
import com.aircast.core.WebPages
import java.net.InetAddress

/** An AirCast TV found on the network, or typed in by address. */
data class Tv(val id: String, val name: String, val host: String, val port: Int) {
    /** What somebody typed, with or without the port that the TV shows behind it. */
    class Address(val host: String, val port: Int?)

    companion object {
        fun of(r: Finder.Receiver) = Tv(r.id.ifEmpty { r.host }, r.name, r.host, r.port)

        /** Blocks for a few seconds, reporting TVs as they are found. Returns how many devices of any kind answered. */
        fun search(local: InetAddress?, found: (Tv) -> Unit): Int = Finder.search(local, App.instance.prefs.lastTv) { r ->
            if (r.id != App.instance.prefs.uuid) found(of(r)) // not this device
        }

        fun typed(text: String): Address? {
            val plain = text.trim().substringAfter("://").substringBefore('/')
            val host = plain.substringBefore(':')
            val port = if (':' in plain) plain.substringAfter(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: return null else null
            val valid = host.split('.').let { p -> p.size == 4 && p.all { (it.toIntOrNull() ?: -1) in 0..255 } }
            return if (valid) Address(host, port) else null
        }

        /** What a TV's code or a link says. Only addresses at home count, so that no website can point a phone elsewhere. */
        fun scanned(text: String): Address? {
            if (text.substringBefore("://", "") !in setOf("http", WebPages.APP_SCHEME)) return null
            return typed(text)?.takeIf { InetAddress.getByName(it.host).isSiteLocalAddress }
        }

        /** The TV that this phone shared to last, also when the router has given it another address since. Blocks for some seconds. */
        fun last(local: InetAddress?): Tv? {
            val p = App.instance.prefs
            val there = p.lastTv.ifEmpty { return null }.let { at(Address(it, null)) }
            if (there != null && (p.lastTvId.isEmpty() || there.id == p.lastTvId)) return there
            var moved: Tv? = null
            search(local) { if (it.id == p.lastTvId) moved = it }
            return moved
        }

        /** Looks at an address more than once, and around it. Blocks for up to some twenty seconds if nothing is there. */
        fun locate(a: Address, local: InetAddress?): Finder.Place = Finder.locate(a.host, { Finder.at(a.host, a.port) }, { Finder.missing(a.host) }) { found ->
            Finder.search(local, a.host) { r -> if (r.id != App.instance.prefs.uuid) found(r) }
        }

        /** The TV at an address, or null. Blocks for some seconds at most. */
        fun at(a: Address): Tv? = Finder.at(a.host, a.port)?.let(::of)
    }
}
