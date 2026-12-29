package com.nova.live

import java.net.URI
import java.util.Locale

object CastCore {

    const val SSDP_ADDR = "239.255.255.250"
    const val SSDP_PORT = 1900
    const val AVT_SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"
    const val RCS_SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
    const val DEVICE_TYPE_MEDIA_RENDERER = "urn:schemas-upnp-org:device:MediaRenderer:1"

    val SEARCH_TARGETS: List<String> = listOf(
        DEVICE_TYPE_MEDIA_RENDERER,
        "urn:dial-multiscreen-org:service:dial:1",
        "urn:schemas-upnp-org:device:MediaServer:1",
        "upnp:rootdevice"
    )

    data class Device(
        val id: String,
        val name: String,
        val model: String,
        val location: String,
        val avTransportUrl: String,
        val renderingControlUrl: String
    ) {
        val controlUrl: String get() = avTransportUrl
        val hasAvTransport: Boolean get() = avTransportUrl.isNotEmpty()
        val hasRenderingControl: Boolean get() = renderingControlUrl.isNotEmpty()
        val host: String get() = hostOf(location)
    }

    data class UpnpError(val code: String = "", val description: String = "")

    data class SoapResponse(val ok: Boolean, val values: Map<String, String>, val error: UpnpError, val raw: String)

    fun buildMsearch(target: String, mx: Int = 2): String {
        val t = target.trim().ifEmpty { DEVICE_TYPE_MEDIA_RENDERER }
        return buildString {
            append("M-SEARCH * HTTP/1.1\r\n")
            append("HOST: $SSDP_ADDR:$SSDP_PORT\r\n")
            append("MAN: \"ssdp:discover\"\r\n")
            append("MX: ${mx.coerceIn(1, 5)}\r\n")
            append("ST: $t\r\n")
            append("USER-AGENT: Nova/2.53 UPnP/1.0 DLNADOC/1.50\r\n")
            append("\r\n")
        }
    }

    fun parseHeaders(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val lines = (raw ?: "").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        if (lines.isEmpty()) return out
        if (!lines[0].uppercase(Locale.ROOT).contains("HTTP/1.1 200") &&
            !lines[0].uppercase(Locale.ROOT).contains("HTTP/1.0 200")
        ) return out
        for (line in lines.drop(1)) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            val k = line.substring(0, i).trim().lowercase(Locale.ROOT)
            val v = line.substring(i + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) out.putIfAbsent(k, v)
        }
        return out
    }

    fun hostOf(url: String): String {
        return try {
            val h = URI(url.trim()).host
            h ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun isLocalHost(host: String): Boolean {
        val h = host.trim().lowercase(Locale.ROOT).removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return false
        if (h == "localhost" || h.endsWith(".local") || !h.contains('.')) return true
        return SecurityReconCore.isPrivateIp(h)
    }

    fun locationFrom(raw: String): String? {
        val headers = parseHeaders(raw)
        val loc = headers["location"]?.trim().orEmpty()
        if (loc.isEmpty()) return null
        if (!loc.startsWith("http://", ignoreCase = true)) return null
        val host = hostOf(loc)
        if (host.isEmpty() || !isLocalHost(host)) return null
        return loc
    }

    fun resolveUrl(base: String, ref: String?): String {
        val r = (ref ?: "").trim()
        if (r.isEmpty()) return ""
        return try {
            URI(base.trim()).resolve(r).toString()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun tag(xml: String, name: String): String {
        val m = Regex("<$name(?:\\s[^>]*)?>([\\s\\S]*?)</$name>", RegexOption.IGNORE_CASE).find(xml) ?: return ""
        return unescape(m.groupValues[1].trim())
    }

    fun normalizeDeviceId(udn: String, location: String): String {
        val u = udn.trim().removePrefix("uuid:").removePrefix("UUID:").lowercase(Locale.ROOT)
        if (u.isNotEmpty()) return u
        return hostOf(location).ifEmpty { location.lowercase(Locale.ROOT) }
    }

    fun parseDescription(xml: String, location: String): Device? {
        if ((xml ?: "").isBlank()) return null
        val body = xml
        val name = tag(body, "friendlyName")
        val udn = tag(body, "UDN")
        val model = tag(body, "modelName")
        if (name.isEmpty() && udn.isEmpty()) return null
        var avt = ""
        var rcs = ""
        val serviceBlocks = Regex("<service(?:\\s[^>]*)?>([\\s\\S]*?)</service>", RegexOption.IGNORE_CASE)
            .findAll(body)
        for (m in serviceBlocks) {
            val block = m.groupValues[1]
            val st = tag(block, "serviceType").lowercase(Locale.ROOT)
            val cu = tag(block, "controlURL")
            if (cu.isEmpty()) continue
            val resolved = resolveUrl(location, cu)
            if (resolved.isEmpty()) continue
            if (avt.isEmpty() && st.contains(":service:avtransport:")) avt = resolved
            if (rcs.isEmpty() && st.contains(":service:renderingcontrol:")) rcs = resolved
        }
        return Device(
            id = normalizeDeviceId(udn, location),
            name = name.ifEmpty { model.ifEmpty { "DLNA Device" } },
            model = model,
            location = location,
            avTransportUrl = avt,
            renderingControlUrl = rcs
        )
    }

    fun mergeDevice(old: Device?, fresh: Device): Device {
        if (old == null) return fresh
        val avt = fresh.avTransportUrl.ifEmpty { old.avTransportUrl }
        val rcs = fresh.renderingControlUrl.ifEmpty { old.renderingControlUrl }
        return fresh.copy(
            name = fresh.name.ifEmpty { old.name },
            model = fresh.model.ifEmpty { old.model },
            avTransportUrl = avt,
            renderingControlUrl = rcs
        )
    }

    fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    fun unescape(raw: String): String = raw
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    fun soapEnvelope(serviceType: String, action: String, args: List<Pair<String, String>> = emptyList()): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">")
        sb.append("<s:Body><u:").append(action).append(" xmlns:u=\"").append(escapeXml(serviceType)).append("\">")
        for ((k, v) in args) {
            sb.append("<").append(k).append(">").append(escapeXml(v)).append("</").append(k).append(">")
        }
        sb.append("</u:").append(action).append("></s:Body></s:Envelope>")
        return sb.toString()
    }

    fun parseSoap(xml: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val rx = Regex("<([A-Za-z_][A-Za-z0-9_.:-]*)(?:\\s[^>]*)?>([^<]*)</\\1>")
        for (m in rx.findAll(xml ?: "")) {
            val k = m.groupValues[1].substringAfter(':')
            val v = unescape(m.groupValues[2].trim())
            if (v.isNotEmpty()) out.putIfAbsent(k, v)
        }
        return out
    }

    fun parseSoapResponse(code: Int, body: String): SoapResponse {
        val values = parseSoap(body)
        val errCode = values["errorCode"].orEmpty()
        val errDesc = values["errorDescription"].orEmpty()
        val fault = errCode.isNotEmpty() || body.contains("<s:Fault", ignoreCase = true) ||
            body.contains(":Fault>", ignoreCase = true)
        val ok = code in 200..299 && !fault
        return SoapResponse(ok, values, if (fault) UpnpError(errCode, errDesc) else UpnpError(), body)
    }

    fun clampVolume(level: Int): Int = level.coerceIn(0, 100)

    fun parseOnOff(raw: String): Int? {
        return when (raw.trim().lowercase(Locale.ROOT)) {
            "1", "true", "on", "yes", "haan", "chalu" -> 1
            "0", "false", "off", "no", "nahi", "band" -> 0
            else -> null
        }
    }

    fun transportStateLabel(state: String): String {
        val s = state.trim().uppercase(Locale.ROOT)
        return when (s) {
            "PLAYING", "PLAY" -> "playing"
            "STOPPED", "STOP" -> "stopped"
            "PAUSED_PLAYBACK", "PAUSED", "PAUSE" -> "paused"
            "TRANSITIONING", "BUFFERING" -> "loading"
            "NO_MEDIA_PRESENT", "NO_MEDIA" -> "no media"
            else -> if (s.isEmpty()) "unknown" else s.lowercase(Locale.ROOT)
        }
    }

    fun isValidMediaUrl(url: String): Boolean {
        val u = url.trim().lowercase(Locale.ROOT)
        return (u.startsWith("http://") || u.startsWith("https://")) && u.length > 8
    }

    fun deviceLine(index: Int, d: Device): String {
        val caps = mutableListOf<String>()
        caps.add(if (d.hasAvTransport) "play/control" else "no AVTransport")
        if (d.hasRenderingControl) caps.add("volume")
        return "${index}. ${d.name}" + (if (d.model.isNotEmpty()) " (${d.model})" else "") +
            " · ${d.host} · ${caps.joinToString(", ")} · id ${d.id}"
    }
}
