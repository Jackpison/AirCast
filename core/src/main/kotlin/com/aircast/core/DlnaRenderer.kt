package com.aircast.core

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** UPnP AV MediaRenderer: lets any DLNA app play videos, music and photos here. */
class DlnaRenderer(
    private val name: String,
    val uuid: String,
    private val control: MediaControl,
    /** Whether a device may control this one. With `ask`, the viewer may be asked, which can block. */
    private val allow: (from: InetAddress, ask: Boolean) -> Boolean = { _, _ -> true },
) : Closeable {
    private class Subscription(val callback: URL, val service: String, @Volatile var expires: Long) { var sequence = 0L }

    private class SoapError(val code: Int, message: String) : Exception(message)

    private val subscriptions = ConcurrentHashMap<String, Subscription>()
    private val events = Executors.newSingleThreadExecutor { Thread(it, "AirCast-dlna-events").apply { isDaemon = true } }
    @Volatile private var current: MediaItemInfo? = null
    @Volatile private var currentMeta = ""
    @Volatile private var pendingLoad = false
    @Volatile private var next: Pair<MediaItemInfo, String>? = null

    /** Search targets to announce over SSDP. */
    val types = listOf("upnp:rootdevice", "uuid:$uuid", Ssdp.MEDIA_RENDERER) + SERVICES.values.map { it.type }

    /** Handles one HTTP request, or returns null when the path is not ours. */
    fun handle(r: HttpRequest): HttpResponse? {
        val path = r.path.removePrefix("/dlna/")
        if (path == r.path) return null
        if (path == "device.xml") return xml(description())
        // Control points are apps. A browser that sends an Origin is some web page trying its luck.
        if (!r.isSameOrigin) return HttpResponse.text(403, "Not for web pages")
        val service = SERVICES[path.substringBefore('/')] ?: return HttpResponse.text(404, "Not found")
        return when (path.substringAfter('/')) {
            "scpd.xml" -> xml(service.scpd())
            "control" -> if (r.method == "POST") soap(service, r) else HttpResponse.text(405, "POST only")
            "event" -> event(path.substringBefore('/'), r)
            else -> HttpResponse.text(404, "Not found")
        }
    }

    private fun xml(body: String, status: Int = 200) =
        HttpResponse(status, "text/xml; charset=\"utf-8\"", ("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n$body").toByteArray())

    private fun description() = buildString {
        append("<root xmlns=\"urn:schemas-upnp-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>")
        append("<device><deviceType>${Ssdp.MEDIA_RENDERER}</deviceType><friendlyName>${Xml.escape(name)}</friendlyName>")
        append("<manufacturer>AirCast</manufacturer><modelName>AirCast</modelName><modelDescription>AirCast media receiver</modelDescription>")
        append("<UDN>uuid:$uuid</UDN><dlna:X_DLNADOC xmlns:dlna=\"urn:schemas-dlna-org:device-1-0\">DMR-1.50</dlna:X_DLNADOC><serviceList>")
        for ((id, s) in SERVICES) {
            append("<service><serviceType>${s.type}</serviceType><serviceId>urn:upnp-org:serviceId:$id</serviceId>")
            append("<SCPDURL>/dlna/$id/scpd.xml</SCPDURL><controlURL>/dlna/$id/control</controlURL>")
            append("<eventSubURL>/dlna/$id/event</eventSubURL></service>")
        }
        append("</serviceList></device></root>")
    }

    private fun soap(service: Service, r: HttpRequest): HttpResponse {
        val action: String
        val args: Map<String, String>
        try {
            val call = Xml.parse(String(r.body, Charsets.UTF_8)).find("Body")?.children()?.firstOrNull() ?: throw IOException("Empty call")
            action = call.simpleName
            args = call.children().associate { it.simpleName to it.textContent }
        } catch (e: IOException) {
            return fault(402, "Invalid Args")
        }
        return try {
            val out = invoke(action, args, r.remote)
            xml(envelope(buildString {
                append("<u:${action}Response xmlns:u=\"${service.type}\">")
                out.forEach { (k, v) -> append("<$k>${Xml.escape(v)}</$k>") }
                append("</u:${action}Response>")
            }))
        } catch (e: SoapError) {
            fault(e.code, e.message!!)
        }
    }

    private fun envelope(body: String) = "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
        "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>$body</s:Body></s:Envelope>"

    private fun fault(code: Int, text: String) = xml(
        envelope("<s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring><detail>" +
            "<UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\"><errorCode>$code</errorCode>" +
            "<errorDescription>${Xml.escape(text)}</errorDescription></UPnPError></detail></s:Fault>"), 500)

    private fun transportState() = if (pendingLoad) "STOPPED" else when (control.state) {
        MediaControl.State.EMPTY -> "NO_MEDIA_PRESENT"
        MediaControl.State.LOADING -> "TRANSITIONING"
        MediaControl.State.PLAYING -> "PLAYING"
        MediaControl.State.PAUSED -> "PAUSED_PLAYBACK"
        MediaControl.State.STOPPED -> "STOPPED"
    }

    private fun invoke(action: String, args: Map<String, String>, from: InetAddress): Map<String, String> {
        // Only choosing something to play brings up a question; other changes need an earlier yes.
        if (action in CHANGES && !allow(from, action in OPENS)) throw SoapError(715, "Refused on the TV")
        return perform(action, args)
    }

    private fun perform(action: String, args: Map<String, String>): Map<String, String> = when (action) {
        "SetAVTransportURI" -> {
            val (item, meta) = item(args["CurrentURI"], args["CurrentURIMetaData"])
            current = item; currentMeta = meta; next = null; pendingLoad = true
            emptyMap()
        }
        "SetNextAVTransportURI" -> {
            next = if (args["NextURI"].isNullOrBlank()) null else item(args["NextURI"], args["NextURIMetaData"])
            emptyMap()
        }
        "Play" -> {
            val item = current ?: throw SoapError(701, "Transition not available")
            if (pendingLoad || control.state == MediaControl.State.STOPPED || control.state == MediaControl.State.EMPTY) {
                pendingLoad = false
                control.load(item)
            } else control.play()
            emptyMap()
        }
        "Pause" -> { control.pause(); emptyMap() }
        "Stop" -> { pendingLoad = current != null; control.stop(); emptyMap() }
        "Seek" -> {
            if (args["Unit"] != "REL_TIME" && args["Unit"] != "ABS_TIME") throw SoapError(710, "Seek mode not supported")
            control.seekTo(parseTime(args["Target"] ?: "") ?: throw SoapError(711, "Illegal seek target"))
            emptyMap()
        }
        "Next" -> { if (!playNext()) throw SoapError(701, "Transition not available"); emptyMap() }
        "Previous" -> { control.seekTo(0); emptyMap() }
        "SetPlayMode" -> emptyMap()
        "GetTransportInfo" -> mapOf(
            "CurrentTransportState" to transportState(), "CurrentTransportStatus" to "OK", "CurrentSpeed" to "1")
        "GetPositionInfo" -> mapOf(
            "Track" to if (current == null) "0" else "1", "TrackDuration" to formatTime(control.durationMs),
            "TrackMetaData" to currentMeta, "TrackURI" to (current?.url ?: ""),
            "RelTime" to formatTime(control.positionMs), "AbsTime" to formatTime(control.positionMs),
            "RelCount" to "2147483647", "AbsCount" to "2147483647")
        "GetMediaInfo" -> mapOf(
            "NrTracks" to if (current == null) "0" else "1", "MediaDuration" to formatTime(control.durationMs),
            "CurrentURI" to (current?.url ?: ""), "CurrentURIMetaData" to currentMeta,
            "NextURI" to (next?.first?.url ?: ""), "NextURIMetaData" to (next?.second ?: ""),
            "PlayMedium" to "NETWORK", "RecordMedium" to "NOT_IMPLEMENTED", "WriteStatus" to "NOT_IMPLEMENTED")
        "GetDeviceCapabilities" -> mapOf(
            "PlayMedia" to "NETWORK", "RecMedia" to "NOT_IMPLEMENTED", "RecQualityModes" to "NOT_IMPLEMENTED")
        "GetTransportSettings" -> mapOf("PlayMode" to "NORMAL", "RecQualityMode" to "NOT_IMPLEMENTED")
        "GetCurrentTransportActions" -> mapOf("Actions" to "Play,Pause,Stop,Seek,Next")
        "GetVolume" -> mapOf("CurrentVolume" to control.volume.toString())
        "SetVolume" -> {
            control.volume = (args["DesiredVolume"]?.toIntOrNull() ?: throw SoapError(402, "Invalid Args")).coerceIn(0, 100)
            changed(); emptyMap()
        }
        "GetMute" -> mapOf("CurrentMute" to if (control.muted) "1" else "0")
        "SetMute" -> { control.muted = args["DesiredMute"]?.lowercase() in setOf("1", "true", "yes"); changed(); emptyMap() }
        "ListPresets" -> mapOf("CurrentPresetNameList" to "FactoryDefaults")
        "SelectPreset" -> emptyMap()
        "GetProtocolInfo" -> mapOf("Source" to "", "Sink" to SINK)
        "GetCurrentConnectionIDs" -> mapOf("ConnectionIDs" to "0")
        "GetCurrentConnectionInfo" -> mapOf(
            "RcsID" to "0", "AVTransportID" to "0", "ProtocolInfo" to "", "PeerConnectionManager" to "",
            "PeerConnectionID" to "-1", "Direction" to "Input", "Status" to "OK")
        else -> throw SoapError(401, "Invalid Action")
    }

    private fun item(uri: String?, meta: String?): Pair<MediaItemInfo, String> {
        val url = uri?.trim().orEmpty()
        if (!isWebLink(url)) throw SoapError(716, "Resource not found")
        val didl = if (meta.isNullOrBlank()) null else runCatching { Xml.parse(meta).children().firstOrNull() }.getOrNull()
        return (didl?.let { Didl.item(it, url) } ?: MediaItemInfo(url, kind = MediaItemInfo.kindOf(null, null, url))) to meta.orEmpty()
    }

    /** Moves on to the queued item, if the control point sent one. Call it when playback ends. */
    fun playNext(): Boolean {
        val (item, meta) = next ?: return false
        current = item; currentMeta = meta; next = null; pendingLoad = false
        control.load(item)
        return true
    }

    // --- Events (GENA) ---

    private fun event(service: String, r: HttpRequest): HttpResponse {
        val sid = r.header("sid")
        when (r.method) {
            "UNSUBSCRIBE" -> { subscriptions.remove(sid ?: ""); return HttpResponse() }
            "SUBSCRIBE" -> {}
            else -> return HttpResponse.text(405, "SUBSCRIBE only")
        }
        val now = System.currentTimeMillis()
        subscriptions.values.removeAll { it.expires < now }
        val headers = { id: String -> mapOf("SID" to id, "TIMEOUT" to "Second-$SUBSCRIPTION_SECONDS", "SERVER" to "AirCast/1.0 UPnP/1.0") }
        if (sid != null) {
            val s = subscriptions[sid] ?: return HttpResponse.text(412, "Unknown subscription")
            s.expires = now + SUBSCRIPTION_SECONDS * 1000
            return HttpResponse(headers = headers(sid))
        }
        val callback = r.header("callback")?.substringAfter('<', "")?.substringBefore('>', "")
        val url = runCatching { URI(callback).toURL() }.getOrNull()
        // Only call back the device that asked, so nobody can aim our requests at a third machine.
        if (url == null || url.protocol != "http" || url.host != r.remote.hostAddress || subscriptions.size >= 32) {
            return HttpResponse.text(412, "Bad callback")
        }
        val id = "uuid:${UUID.randomUUID()}"
        val s = Subscription(url, service, now + SUBSCRIPTION_SECONDS * 1000)
        subscriptions[id] = s
        events.execute { Thread.sleep(50); notify(id, s) }
        return HttpResponse(headers = headers(id))
    }

    /** Call whenever playback state, volume or mute changes. */
    fun changed() {
        if (subscriptions.isEmpty() || events.isShutdown) return
        // close() may come in between.
        runCatching { events.execute { subscriptions.forEach { (id, s) -> if (s.service != "ConnectionManager") notify(id, s) } } }
    }

    private fun lastChange(service: String): String {
        val body = if (service == "AVTransport") {
            "<TransportState val=\"${transportState()}\"/><AVTransportURI val=\"${Xml.escape(current?.url ?: "")}\"/>" +
                "<CurrentTrackDuration val=\"${formatTime(control.durationMs)}\"/>" +
                "<CurrentTrackMetaData val=\"${Xml.escape(currentMeta)}\"/>"
        } else {
            "<Volume channel=\"Master\" val=\"${control.volume}\"/><Mute channel=\"Master\" val=\"${if (control.muted) 1 else 0}\"/>"
        }
        val ns = if (service == "AVTransport") "AVT" else "RCS"
        return "<Event xmlns=\"urn:schemas-upnp-org:metadata-1-0/$ns/\"><InstanceID val=\"0\">$body</InstanceID></Event>"
    }

    private fun notify(id: String, s: Subscription) {
        if (s.expires < System.currentTimeMillis()) { subscriptions.remove(id); return }
        val props = if (s.service == "ConnectionManager") {
            "<e:property><SinkProtocolInfo>$SINK</SinkProtocolInfo></e:property><e:property><CurrentConnectionIDs>0</CurrentConnectionIDs></e:property>"
        } else "<e:property><LastChange>${Xml.escape(lastChange(s.service))}</LastChange></e:property>"
        val body = ("<?xml version=\"1.0\"?><e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\">$props</e:propertyset>").toByteArray()
        try {
            Socket().use { socket ->
                val port = if (s.callback.port > 0) s.callback.port else 80
                socket.connect(InetSocketAddress(s.callback.host, port), 1500)
                socket.soTimeout = 1500
                socket.getOutputStream().apply {
                    write(("NOTIFY ${s.callback.file.ifEmpty { "/" }} HTTP/1.1\r\nHOST: ${s.callback.host}:$port\r\n" +
                        "CONTENT-TYPE: text/xml; charset=\"utf-8\"\r\nNT: upnp:event\r\nNTS: upnp:propchange\r\nSID: $id\r\n" +
                        "SEQ: ${s.sequence++}\r\nCONTENT-LENGTH: ${body.size}\r\nCONNECTION: close\r\n\r\n").toByteArray() + body)
                    flush()
                }
                socket.getInputStream().read()
            }
        } catch (e: IOException) {
            subscriptions.remove(id)
        }
    }

    override fun close() { events.shutdownNow(); subscriptions.clear() }

    /** [actions]: name to its arguments, "<" marking an output, each tied to a state variable. */
    private class Service(val type: String, val actions: Map<String, List<String>>, val evented: Set<String>) {
        fun scpd() = buildString {
            append("<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion><actionList>")
            val variables = LinkedHashSet<String>(evented)
            for ((action, args) in actions) {
                append("<action><name>$action</name><argumentList>")
                for (a in args) {
                    val out = a.startsWith("<")
                    val name = a.removePrefix("<").substringBefore('=')
                    val variable = a.substringAfter('=', "A_ARG_TYPE_$name")
                    variables += variable
                    append("<argument><name>$name</name><direction>${if (out) "out" else "in"}</direction>")
                    append("<relatedStateVariable>$variable</relatedStateVariable></argument>")
                }
                append("</argumentList></action>")
            }
            append("</actionList><serviceStateTable>")
            for (v in variables) {
                val type = when (v) { "Volume" -> "ui2"; "Mute" -> "boolean"; "A_ARG_TYPE_InstanceID" -> "ui4"; else -> "string" }
                append("<stateVariable sendEvents=\"${if (v in evented) "yes" else "no"}\"><name>$v</name><dataType>$type</dataType>")
                if (v == "Volume") append("<allowedValueRange><minimum>0</minimum><maximum>100</maximum><step>1</step></allowedValueRange>")
                append("</stateVariable>")
            }
            append("</serviceStateTable></scpd>")
        }
    }

    private companion object {
        const val SUBSCRIPTION_SECONDS = 1800L
        val OPENS = setOf("SetAVTransportURI", "SetNextAVTransportURI")
        val CHANGES = OPENS + setOf("Play", "Pause", "Stop", "Seek", "Next", "Previous", "SetVolume", "SetMute")
        val SINK = listOf("video/mp4", "video/x-matroska", "video/webm", "video/mpeg", "video/mp2t", "video/x-msvideo",
            "video/quicktime", "video/3gpp", "application/vnd.apple.mpegurl", "application/x-mpegURL", "application/dash+xml",
            "audio/mpeg", "audio/mp4", "audio/aac", "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/ogg", "audio/L16",
            "image/jpeg", "image/png", "image/gif", "image/webp").joinToString(",") { "http-get:*:$it:*" }
        val SERVICES = linkedMapOf(
            "AVTransport" to Service("urn:schemas-upnp-org:service:AVTransport:1", linkedMapOf(
                "SetAVTransportURI" to listOf("InstanceID", "CurrentURI=AVTransportURI", "CurrentURIMetaData=AVTransportURIMetaData"),
                "SetNextAVTransportURI" to listOf("InstanceID", "NextURI=NextAVTransportURI", "NextURIMetaData=NextAVTransportURIMetaData"),
                "Play" to listOf("InstanceID", "Speed=TransportPlaySpeed"), "Pause" to listOf("InstanceID"),
                "Stop" to listOf("InstanceID"), "Next" to listOf("InstanceID"), "Previous" to listOf("InstanceID"),
                "Seek" to listOf("InstanceID", "Unit=A_ARG_TYPE_SeekMode", "Target=A_ARG_TYPE_SeekTarget"),
                "SetPlayMode" to listOf("InstanceID", "NewPlayMode=CurrentPlayMode"),
                "GetTransportInfo" to listOf("InstanceID", "<CurrentTransportState=TransportState",
                    "<CurrentTransportStatus=TransportStatus", "<CurrentSpeed=TransportPlaySpeed"),
                "GetPositionInfo" to listOf("InstanceID", "<Track=CurrentTrack", "<TrackDuration=CurrentTrackDuration",
                    "<TrackMetaData=CurrentTrackMetaData", "<TrackURI=CurrentTrackURI", "<RelTime=RelativeTimePosition",
                    "<AbsTime=AbsoluteTimePosition", "<RelCount=RelativeCounterPosition", "<AbsCount=AbsoluteCounterPosition"),
                "GetMediaInfo" to listOf("InstanceID", "<NrTracks=NumberOfTracks", "<MediaDuration=CurrentMediaDuration",
                    "<CurrentURI=AVTransportURI", "<CurrentURIMetaData=AVTransportURIMetaData", "<NextURI=NextAVTransportURI",
                    "<NextURIMetaData=NextAVTransportURIMetaData", "<PlayMedium=PlaybackStorageMedium",
                    "<RecordMedium=RecordStorageMedium", "<WriteStatus=RecordMediumWriteStatus"),
                "GetDeviceCapabilities" to listOf("InstanceID", "<PlayMedia=PossiblePlaybackStorageMedia",
                    "<RecMedia=PossibleRecordStorageMedia", "<RecQualityModes=PossibleRecordQualityModes"),
                "GetTransportSettings" to listOf("InstanceID", "<PlayMode=CurrentPlayMode", "<RecQualityMode=CurrentRecordQualityMode"),
                "GetCurrentTransportActions" to listOf("InstanceID", "<Actions=CurrentTransportActions"),
            ), setOf("LastChange")),
            "RenderingControl" to Service("urn:schemas-upnp-org:service:RenderingControl:1", linkedMapOf(
                "ListPresets" to listOf("InstanceID", "<CurrentPresetNameList=PresetNameList"),
                "SelectPreset" to listOf("InstanceID", "PresetName"),
                "GetVolume" to listOf("InstanceID", "Channel", "<CurrentVolume=Volume"),
                "SetVolume" to listOf("InstanceID", "Channel", "DesiredVolume=Volume"),
                "GetMute" to listOf("InstanceID", "Channel", "<CurrentMute=Mute"),
                "SetMute" to listOf("InstanceID", "Channel", "DesiredMute=Mute"),
            ), setOf("LastChange")),
            "ConnectionManager" to Service("urn:schemas-upnp-org:service:ConnectionManager:1", linkedMapOf(
                "GetProtocolInfo" to listOf("<Source=SourceProtocolInfo", "<Sink=SinkProtocolInfo"),
                "GetCurrentConnectionIDs" to listOf("<ConnectionIDs=CurrentConnectionIDs"),
                "GetCurrentConnectionInfo" to listOf("ConnectionID", "<RcsID", "<AVTransportID", "<ProtocolInfo",
                    "<PeerConnectionManager", "<PeerConnectionID", "<Direction", "<Status"),
            ), setOf("SourceProtocolInfo", "SinkProtocolInfo", "CurrentConnectionIDs")),
        )
    }
}
