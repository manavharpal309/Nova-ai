package com.nova.live

import android.content.Context
import android.net.wifi.WifiManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.Locale
import java.util.concurrent.TimeUnit

object CastTool {

    private const val PREFS = "nova_cast"
    private const val KEY = "devices_v1"
    private val XML = "text/xml; charset=\"utf-8\"".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private val fetchClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun provided(args: JSONObject, vararg names: String): String {
        for (n in names) {
            val v = args.optString(n).trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun deviceToJson(d: CastCore.Device): JSONObject = JSONObject()
        .put("id", d.id)
        .put("name", d.name)
        .put("model", d.model)
        .put("location", d.location)
        .put("avt", d.avTransportUrl)
        .put("rcs", d.renderingControlUrl)

    private fun deviceFromJson(o: JSONObject): CastCore.Device? {
        val id = o.optString("id")
        val loc = o.optString("location")
        if (id.isEmpty() || loc.isEmpty()) return null
        return CastCore.Device(
            id = id,
            name = o.optString("name").ifEmpty { "DLNA Device" },
            model = o.optString("model"),
            location = loc,
            avTransportUrl = o.optString("avt"),
            renderingControlUrl = o.optString("rcs")
        )
    }

    private fun load(ctx: Context): List<CastCore.Device> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<CastCore.Device>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                deviceFromJson(o)?.let { out.add(it) }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun save(ctx: Context, devices: List<CastCore.Device>) {
        val arr = JSONArray()
        for (d in devices) arr.put(deviceToJson(d))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    private fun mergeLists(old: List<CastCore.Device>, fresh: List<CastCore.Device>): List<CastCore.Device> {
        val out = old.toMutableList()
        for (d in fresh) {
            val i = out.indexOfFirst { it.id == d.id || it.host == d.host }
            if (i >= 0) out[i] = CastCore.mergeDevice(out[i], d) else out.add(d)
        }
        return out
    }

    private fun fetchText(url: String): String? {
        return try {
            val req = Request.Builder().url(url).header("User-Agent", "Nova/2.53 UPnP/1.0").get().build()
            fetchClient.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                r.body?.string()?.take(200_000)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun discover(ctx: Context, timeoutMs: Int): List<CastCore.Device> {
        val locations = LinkedHashSet<String>()
        var lock: WifiManager.MulticastLock? = null
        try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                lock = wm.createMulticastLock("nova-cast")
                lock.setReferenceCounted(false)
                lock.acquire()
            }
        } catch (_: Throwable) {
            lock = null
        }
        var socket: DatagramSocket? = null
        try {
            val sock = DatagramSocket()
            socket = sock
            sock.soTimeout = 250
            val group = InetAddress.getByName(CastCore.SSDP_ADDR)
            val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(1200, 8000)
            var round = 0
            while (round < 2 && System.currentTimeMillis() < deadline - 400) {
                for (t in CastCore.SEARCH_TARGETS) {
                    val payload = CastCore.buildMsearch(t, 2).toByteArray(Charsets.UTF_8)
                    try {
                        sock.send(DatagramPacket(payload, payload.size, group, CastCore.SSDP_PORT))
                    } catch (_: Throwable) {
                    }
                }
                round++
                val roundEnd = minOf(deadline, System.currentTimeMillis() + (if (round == 1) 700L else 2000L))
                while (System.currentTimeMillis() < roundEnd) {
                    val buf = ByteArray(4096)
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                        val raw = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        CastCore.locationFrom(raw)?.let { locations.add(it) }
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Throwable) {
                        break
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            try {
                socket?.close()
            } catch (_: Throwable) {
            }
            try {
                lock?.release()
            } catch (_: Throwable) {
            }
        }
        val out = mutableListOf<CastCore.Device>()
        for (loc in locations) {
            val xml = fetchText(loc) ?: continue
            val d = CastCore.parseDescription(xml, loc) ?: continue
            if (!d.hasAvTransport && !d.hasRenderingControl) continue
            val i = out.indexOfFirst { it.id == d.id || it.host == d.host }
            if (i >= 0) out[i] = CastCore.mergeDevice(out[i], d) else out.add(d)
        }
        return out
    }

    private fun matchDevice(devices: List<CastCore.Device>, key: String): CastCore.Device? {
        val k = key.trim()
        if (k.isEmpty()) return null
        k.toIntOrNull()?.let { idx -> if (idx in 1..devices.size) return devices[idx - 1] }
        devices.firstOrNull { it.id.equals(k, ignoreCase = true) }?.let { return it }
        devices.firstOrNull { k.length >= 4 && it.id.startsWith(k.lowercase(Locale.ROOT)) }?.let { return it }
        val exact = devices.filter { it.name.equals(k, ignoreCase = true) }
        if (exact.size == 1) return exact[0]
        val partial = devices.filter { it.name.contains(k, ignoreCase = true) || it.model.contains(k, ignoreCase = true) }
        if (partial.size == 1) return partial[0]
        return null
    }

    private fun deviceListText(devices: List<CastCore.Device>): String =
        devices.mapIndexed { i, d -> CastCore.deviceLine(i + 1, d) }.joinToString("\n")

    private fun resolveDevice(ctx: Context, args: JSONObject): Pair<CastCore.Device?, String?> {
        val key = provided(args, "device", "name", "id", "tv", "target", "index")
        var devices = load(ctx)
        if (devices.isEmpty()) {
            val found = discover(ctx, 2500)
            if (found.isNotEmpty()) {
                devices = mergeLists(devices, found)
                save(ctx, devices)
            }
        }
        if (devices.isEmpty()) {
            return null to "Koi DLNA/UPnP media device nahi mila. Phone aur TV/speaker ek hi Wi-Fi par hone chahiye. 'media_cast action=discover' se dobara scan karo."
        }
        if (key.isEmpty()) {
            if (devices.size == 1) return devices[0] to null
            return null to "Kaunsa device? device=<naam ya index> do. Available:\n${deviceListText(devices)}"
        }
        matchDevice(devices, key)?.let { return it to null }
        val found = discover(ctx, 2500)
        if (found.isNotEmpty()) {
            devices = mergeLists(devices, found)
            save(ctx, devices)
            matchDevice(devices, key)?.let { return it to null }
        }
        return null to "Device '$key' nahi mila. Available:\n${deviceListText(devices)}"
    }

    private fun errorLine(r: CastCore.SoapResponse): String {
        if (r.error.code.isNotEmpty()) {
            return "UPnP error ${r.error.code}" + (if (r.error.description.isNotEmpty()) ": ${r.error.description}" else "")
        }
        val raw = r.raw.trim()
        return if (raw.isEmpty()) "device ne jawab nahi diya" else raw.take(160)
    }

    private fun soapCall(
        serviceType: String,
        controlUrl: String,
        action: String,
        args: List<Pair<String, String>>
    ): CastCore.SoapResponse {
        return try {
            val envelope = CastCore.soapEnvelope(serviceType, action, args)
            val req = Request.Builder()
                .url(controlUrl)
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .header("SOAPACTION", "\"$serviceType#$action\"")
                .header("User-Agent", "Nova/2.53 UPnP/1.0 DLNADOC/1.50")
                .post(envelope.toRequestBody(XML))
                .build()
            client.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                CastCore.parseSoapResponse(r.code, body)
            }
        } catch (t: Throwable) {
            CastCore.SoapResponse(false, emptyMap(), CastCore.UpnpError("", t.message ?: t.javaClass.simpleName), "")
        }
    }

    private fun devJson(d: CastCore.Device): JSONObject =
        JSONObject().put("id", d.id).put("name", d.name).put("model", d.model).put("host", d.host)

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "discover" }
        return try {
            when (action) {
                "discover", "scan", "refresh" -> discoverAction(ctx, args)
                "list", "devices" -> listAction(ctx)
                "play", "cast", "open" -> play(ctx, args)
                "pause" -> simpleAvt(ctx, args, "Pause", "pause")
                "stop" -> simpleAvt(ctx, args, "Stop", "stop")
                "status", "state", "info" -> status(ctx, args)
                "volume", "set_volume" -> volume(ctx, args)
                "mute", "set_mute" -> mute(ctx, args)
                "seek" -> seek(ctx, args)
                "clear", "forget" -> clear(ctx, args)
                else -> fail("Unknown media_cast action: $action. Use discover, list, play, pause, stop, status, volume, mute, seek or clear.")
            }
        } catch (t: Throwable) {
            fail("Media cast failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun discoverAction(ctx: Context, args: JSONObject): JSONObject {
        val timeout = args.optInt("timeout", 2500).coerceIn(1200, 8000)
        val found = discover(ctx, timeout)
        val merged = mergeLists(load(ctx), found)
        save(ctx, merged)
        if (found.isEmpty()) {
            val cachedNote = if (merged.isNotEmpty()) "\nPichhli baar ke saved devices:\n${deviceListText(merged)}" else ""
            return ok(
                "SSDP scan me koi DLNA/UPnP media device nahi mila (${timeout / 1000}s).\n" +
                    "Tips: TV/speaker ka Wi-Fi on ho aur phone same network par ho; TV me 'Remote Control / DLNA / UPnP' setting on karo; hotspot par multicast block ho sakta hai." + cachedNote
            ) {
                put("found", 0)
                put("devices", JSONArray())
            }
        }
        val arr = JSONArray()
        for (d in found) arr.put(deviceToJson(d))
        return ok("Media devices mile (${found.size}) — control ke liye action=play/status/volume me device=<naam ya index> do:\n${deviceListText(found)}") {
            put("found", found.size)
            put("devices", arr)
        }
    }

    private fun listAction(ctx: Context): JSONObject {
        val cached = load(ctx)
        if (cached.isEmpty()) {
            return ok("Abhi koi saved media device nahi hai. 'media_cast action=discover' se scan karo.") {
                put("count", 0)
                put("devices", JSONArray())
            }
        }
        val arr = JSONArray()
        for (d in cached) arr.put(deviceToJson(d))
        return ok("Saved media devices (${cached.size}):\n${deviceListText(cached)}") {
            put("count", cached.size)
            put("devices", arr)
        }
    }

    private fun play(ctx: Context, args: JSONObject): JSONObject {
        val url = provided(args, "url", "media", "uri", "link")
        if (!CastCore.isValidMediaUrl(url)) {
            return fail("http:// ya https:// media URL do (jaise 'media_cast action=play device=TV url=https://.../video.mp4').")
        }
        val (device, err) = resolveDevice(ctx, args)
        if (device == null) return fail(err ?: "Device nahi mila.")
        if (!device.hasAvTransport) {
            return fail("${device.name} AVTransport support nahi karta (sirf volume control ho sakta hai). Kisi DLNA renderer/TV par try karo.")
        }
        val meta = provided(args, "metadata", "meta")
        val set = soapCall(
            CastCore.AVT_SERVICE, device.avTransportUrl, "SetAVTransportURI",
            listOf("InstanceID" to "0", "CurrentURI" to url, "CurrentURIMetaData" to meta)
        )
        if (!set.ok) return fail("${device.name} par URL set nahi hua: ${errorLine(set)}") { put("device", devJson(device)) }
        val play = soapCall(
            CastCore.AVT_SERVICE, device.avTransportUrl, "Play",
            listOf("InstanceID" to "0", "Speed" to "1")
        )
        if (!play.ok) {
            return fail("${device.name} par URI set ho gaya, par Play fail: ${errorLine(play)}") {
                put("device", devJson(device))
                put("uri_set", true)
            }
        }
        return ok("${device.name} par play ho raha hai: $url") {
            put("device", devJson(device))
            put("uri", url)
        }
    }

    private fun simpleAvt(ctx: Context, args: JSONObject, soapAction: String, label: String): JSONObject {
        val (device, err) = resolveDevice(ctx, args)
        if (device == null) return fail(err ?: "Device nahi mila.")
        if (!device.hasAvTransport) return fail("${device.name} AVTransport support nahi karta, $label nahi ho sakta.") { put("device", devJson(device)) }
        val r = soapCall(CastCore.AVT_SERVICE, device.avTransportUrl, soapAction, listOf("InstanceID" to "0"))
        if (!r.ok) return fail("${device.name}: $label fail — ${errorLine(r)}") { put("device", devJson(device)) }
        return ok("${device.name}: $label ho gaya.") { put("device", devJson(device)) }
    }

    private fun status(ctx: Context, args: JSONObject): JSONObject {
        val (device, err) = resolveDevice(ctx, args)
        if (device == null) return fail(err ?: "Device nahi mila.")
        val lines = mutableListOf<String>()
        lines.add("${device.name}" + (if (device.model.isNotEmpty()) " (${device.model})" else "") + " · ${device.host}")
        val extra = JSONObject().put("device", devJson(device))
        var gotSomething = false
        if (device.hasAvTransport) {
            val info = soapCall(CastCore.AVT_SERVICE, device.avTransportUrl, "GetTransportInfo", listOf("InstanceID" to "0"))
            if (info.ok) {
                gotSomething = true
                val state = info.values["CurrentTransportState"].orEmpty()
                val status = info.values["CurrentTransportStatus"].orEmpty()
                val speed = info.values["CurrentSpeed"].orEmpty()
                lines.add("State: ${CastCore.transportStateLabel(state)}" + (if (state.isNotEmpty()) " ($state)" else ""))
                if (status.isNotEmpty()) lines.add("Transport status: $status")
                if (speed.isNotEmpty()) lines.add("Speed: $speed")
                extra.put("state", state).put("transport_status", status)
            } else {
                lines.add("Transport info: ${errorLine(info)}")
            }
        } else {
            lines.add("AVTransport: support nahi")
        }
        if (device.hasRenderingControl) {
            val vol = soapCall(CastCore.RCS_SERVICE, device.renderingControlUrl, "GetVolume", listOf("InstanceID" to "0", "Channel" to "Master"))
            if (vol.ok) {
                gotSomething = true
                val v = vol.values["CurrentVolume"]?.toIntOrNull()
                if (v != null) {
                    lines.add("Volume: $v%")
                    extra.put("volume", v)
                }
            } else {
                lines.add("Volume: ${errorLine(vol)}")
            }
            val mute = soapCall(CastCore.RCS_SERVICE, device.renderingControlUrl, "GetMute", listOf("InstanceID" to "0", "Channel" to "Master"))
            if (mute.ok) {
                val m = mute.values["CurrentMute"]
                if (m != null) {
                    lines.add("Mute: ${if (m == "1") "on" else "off"}")
                    extra.put("mute", m == "1")
                }
            }
        } else {
            lines.add("Volume control: support nahi")
        }
        if (!gotSomething && !device.hasRenderingControl) {
            return fail("${device.name} se status nahi mila. Device offline ho sakta hai — 'media_cast action=discover' se refresh karo.\n" + lines.joinToString("\n"))
        }
        return ok(lines.joinToString("\n")) { put("device", devJson(device)); extra.keys().forEach { k -> if (k != "device") put(k, extra.get(k)) } }
    }

    private fun volume(ctx: Context, args: JSONObject): JSONObject {
        val (device, err) = resolveDevice(ctx, args)
        if (device == null) return fail(err ?: "Device nahi mila.")
        if (!device.hasRenderingControl) return fail("${device.name} volume control (RenderingControl) support nahi karta.") { put("device", devJson(device)) }
        val raw = provided(args, "level", "volume", "value")
        val level = raw.toIntOrNull() ?: return fail("Volume ka level 0-100 do, jaise 'media_cast action=volume device=TV level=35'.")
        val clamped = CastCore.clampVolume(level)
        val r = soapCall(
            CastCore.RCS_SERVICE, device.renderingControlUrl, "SetVolume",
            listOf("InstanceID" to "0", "Channel" to "Master", "DesiredVolume" to clamped.toString())
        )
        if (!r.ok) return fail("${device.name}: volume set fail — ${errorLine(r)}") { put("device", devJson(device)) }
        val note = if (clamped != level) " (maine $clamped kar diya, allowed range 0-100 hai)" else ""
        return ok("${device.name} ka volume $clamped% ho gaya$note.") {
            put("device", devJson(device))
            put("volume", clamped)
        }
    }

    private fun mute(ctx: Context, args: JSONObject): JSONObject {
        val (device, err) = resolveDevice(ctx, args)
        if (device == null) return fail(err ?: "Device nahi mila.")
        if (!device.hasRenderingControl) return fail("${device.name} mute (RenderingControl) support nahi karta.") { put("device", devJson(device)) }
        val raw = provided(args, "mute", "value", "on", "state")
        val flag = CastCore.parseOnOff(raw) ?: return fail("Mute on ya off karna hai? 'mute=on' ya 'mute=off' bhejo.")
        val r = soapCall(
            CastCore.RCS_SERVICE, device.renderingControlUrl, "SetMute",
            listOf("InstanceID" to "0", "Channel" to "Master", "DesiredMute" to flag.toString())
        )
        if (!r.ok) return fail("${device.name}: mute set fail — ${errorLine(r)}") { put("device", devJson(device)) }
        return ok("${device.name}: mute ${if (flag == 1) "on" else "off"} ho gaya.") {
            put("device", devJson(device))
            put("mute", flag == 1)
        }
    }

    private fun seek(ctx: Context, args: JSONObject): JSONObject {
        val (device, err) = resolveDevice(ctx, args)
        if (device == null) return fail(err ?: "Device nahi mila.")
        if (!device.hasAvTransport) return fail("${device.name} AVTransport support nahi karta, seek nahi ho sakta.") { put("device", devJson(device)) }
        val target = provided(args, "to", "position", "target", "time")
        if (!Regex("^\\d{1,2}:\\d{2}:\\d{2}$").matches(target)) {
            return fail("Seek target HH:MM:SS format me do (jaise 00:02:30).")
        }
        val r = soapCall(
            CastCore.AVT_SERVICE, device.avTransportUrl, "Seek",
            listOf("InstanceID" to "0", "Unit" to "REL_TIME", "Target" to target)
        )
        if (!r.ok) return fail("${device.name}: seek fail — ${errorLine(r)}") { put("device", devJson(device)); put("target", target) }
        return ok("${device.name}: $target par seek ho gaya.") {
            put("device", devJson(device))
            put("target", target)
        }
    }

    private fun clear(ctx: Context, args: JSONObject): JSONObject {
        if (!args.optBoolean("confirm", false)) {
            return fail("Saved media devices hatane ke liye confirm=true bhejo.")
        }
        val count = load(ctx).size
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        return ok("Saved media devices clear ($count hataye).") { put("deleted", count) }
    }
}
