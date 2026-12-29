package com.aircast.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import org.w3c.dom.Element

/** Browses DLNA media servers (a NAS, Plex, Jellyfin, a PC) on the network. */
class DlnaServer private constructor(val name: String, val id: String, private val control: URL, private val type: String) {
    sealed interface Entry { val title: String }
    data class Folder(val id: String, override val title: String, val count: Int) : Entry
    data class Item(val media: MediaItemInfo) : Entry { override val title get() = media.title }

    /** Lists a folder; "0" is the top. Blocks. */
    fun browse(folder: String = "0", limit: Int = 2000): List<Entry> {
        val out = ArrayList<Entry>()
        while (out.size < limit) {
            val body = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:Browse xmlns:u=\"$type\">" +
                "<ObjectID>${Xml.escape(folder)}</ObjectID><BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter>" +
                "<StartingIndex>${out.size}</StartingIndex><RequestedCount>200</RequestedCount><SortCriteria></SortCriteria>" +
                "</u:Browse></s:Body></s:Envelope>"
            val reply = Xml.parse(http(control, body, "\"$type#Browse\""))
            val page = parseEntries(reply.find("Result")?.textContent ?: break)
            out += page
            val total = reply.find("TotalMatches")?.textContent?.trim()?.toIntOrNull() ?: 0
            if (page.isEmpty() || out.size >= total) break
        }
        return out
    }

    companion object {
        fun parseEntries(didl: String): List<Entry> = Xml.parse(didl).children().mapNotNull { e ->
            when (e.simpleName) {
                "container" -> Folder(e.getAttribute("id"), e.children("title").firstOrNull()?.textContent.orEmpty().trim(),
                    e.getAttribute("childCount").toIntOrNull() ?: -1)
                "item" -> Didl.item(e)?.let { Item(it) }
                else -> null
            }
        }

        /** Finds servers for a few seconds. Blocks. */
        fun discover(local: InetAddress?, seconds: Int = 4, found: (DlnaServer) -> Unit) =
            Ssdp.search(Ssdp.MEDIA_SERVER, local, seconds) { f ->
                runCatching { connect(URL(f.location ?: return@search)) }.getOrNull()?.let(found)
            }

        fun connect(location: URL): DlnaServer? {
            val device = Xml.parse(http(location, null, null))
            val service = device.findAll("service").firstOrNull {
                it.find("serviceType")?.textContent?.contains(":ContentDirectory:") == true
            } ?: return null
            val base = device.children("URLBase").firstOrNull()?.textContent?.trim()?.ifEmpty { null } ?: location.toString()
            return DlnaServer(
                device.find("friendlyName")?.textContent?.trim().orEmpty().ifEmpty { location.host },
                device.find("UDN")?.textContent?.trim() ?: location.toString(),
                URI(base).resolve(service.find("controlURL")!!.textContent.trim()).toURL(),
                service.find("serviceType")!!.textContent.trim(),
            )
        }

        private fun http(url: URL, post: String?, action: String?): String {
            if (url.protocol != "http" && url.protocol != "https") throw IOException("Not a web address")
            val c = url.openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 3000; c.readTimeout = 10_000
                if (post != null) {
                    c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                    c.setRequestProperty("SOAPACTION", action)
                    c.outputStream.use { it.write(post.toByteArray()) }
                }
                if (c.responseCode != 200) throw IOException("The media server answered ${c.responseCode}")
                val out = ByteArrayOutputStream()
                c.inputStream.use { input ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        if (out.size() > 8 * 1024 * 1024) throw IOException("The media server sent too much data")
                    }
                }
                return out.toString("UTF-8")
            } finally {
                c.disconnect()
            }
        }
    }
}

internal object Didl {
    fun item(e: Element, url: String? = null): MediaItemInfo? {
        val resources = e.children("res")
        val res = resources.firstOrNull { it.textContent.trim() == url }
            ?: resources.firstOrNull { it.getAttribute("protocolInfo").startsWith("http-get") } ?: resources.firstOrNull()
        val link = (url ?: res?.textContent?.trim())?.takeIf(::isWebLink) ?: return null
        val mime = res?.getAttribute("protocolInfo")?.split(':')?.getOrNull(2)?.takeIf { '/' in it }
        val upnpClass = e.children("class").firstOrNull()?.textContent
        return MediaItemInfo(
            url = link,
            title = e.children("title").firstOrNull()?.textContent.orEmpty().trim(),
            kind = MediaItemInfo.kindOf(mime, upnpClass, link),
            mime = mime,
            artist = (e.children("artist").firstOrNull() ?: e.children("creator").firstOrNull())?.textContent.orEmpty().trim(),
            artUrl = e.children("albumArtURI").firstOrNull()?.textContent?.trim()?.ifEmpty { null },
            durationMs = res?.getAttribute("duration")?.let { parseTime(it) } ?: 0,
        )
    }
}
