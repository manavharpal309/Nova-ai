package com.nova.live

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object CustomTools {
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val NAME_RE = Regex("[^a-z0-9_]+")
    private val PLACEHOLDER = Regex("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*\\}\\}")
    private val MCP_ID = AtomicInteger(1)
    private val HTTP_METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val mcpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    private fun appCtx(context: Context?): Context? =
        context?.applicationContext ?: NovaApp.appContext

    private data class HttpTool(
        val fnName: String,
        val rawName: String,
        val description: String,
        val method: String,
        val url: String,
        val headers: JSONObject,
        val body: String,
        val params: JSONObject
    )

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun slug(value: String): String {
        val s = value.trim().lowercase(Locale.US).replace(NAME_RE, "_").trim('_')
        return s.ifEmpty { "tool" }
    }

    private fun uniqueFnName(base: String, used: MutableSet<String>): String {
        var candidate = base.take(64)
        var n = 2
        while (!used.add(candidate)) {
            val suffix = "_$n"
            candidate = base.take(64 - suffix.length) + suffix
            n++
        }
        return candidate
    }

    private fun parseAuthored(raw: String?, wrapperKey: String): JSONArray? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        return try {
            if (text.startsWith("[")) JSONArray(text)
            else JSONObject(text).optJSONArray(wrapperKey)
        } catch (_: Throwable) {
            null
        }
    }

    // ---------- Custom HTTP tools ----------

    fun rawCustomTools(ctx: Context): String =
        Prefs.secret(ctx, Prefs.KEY_CUSTOM_TOOLS)

    private fun loadHttpTools(ctx: Context): List<HttpTool> {
        val arr = parseAuthored(Prefs.secret(ctx, Prefs.KEY_CUSTOM_TOOLS), "tools") ?: return emptyList()
        val out = mutableListOf<HttpTool>()
        val used = mutableSetOf<String>()
        val reserved = setOf(
            "HTTP Tool", "MCP", "MCP Sync", "Gemini", "Gemini Live", "Gemini Image",
            "DeepSeek", "OpenRouter", "Pollinations"
        )
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rawName = obj.optString("name").trim()
            val url = obj.optString("url").trim()
            if (rawName.isEmpty() || url.isEmpty()) continue
            val slugName = slug(rawName)
            val base = (if (slugName.startsWith("custom_")) slugName else "custom_$slugName")
            val fnName = uniqueFnName(base, used)
            val method = obj.optString("method", "GET").trim().uppercase(Locale.US)
                .ifEmpty { "GET" }.let { if (it in HTTP_METHODS) it else "GET" }
            val headers = obj.optJSONObject("headers") ?: JSONObject()
            val params = obj.optJSONObject("params") ?: JSONObject()
            val description = obj.optString("description").trim()
                .ifEmpty { "Custom HTTP tool $rawName ($method $url)" }
            out.add(
                HttpTool(
                    fnName = fnName,
                    rawName = rawName,
                    description = description,
                    method = method,
                    url = url,
                    headers = headers,
                    body = obj.optString("body", ""),
                    params = params
                )
            )
        }
        return out
    }

    fun saveCustomTools(ctx: Context, raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) {
            Prefs.saveSecret(ctx, Prefs.KEY_CUSTOM_TOOLS, "")
            return null
        }
        val arr = parseAuthored(text, "tools")
            ?: return "Invalid JSON — JSON array ya {\"tools\":[...]} format use karo"
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return "Tool #${i + 1} object nahi hai"
            if (obj.optString("name").isBlank()) return "Tool #${i + 1}: name khali hai"
            val url = obj.optString("url").trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                return "Tool #${i + 1}: url http:// ya https:// se start hona chahiye"
            }
            val method = obj.optString("method", "GET").trim().uppercase(Locale.US)
            if (method.isNotEmpty() && method !in HTTP_METHODS) {
                return "Tool #${i + 1}: method GET/POST/PUT/PATCH/DELETE/HEAD me se ho"
            }
            if (obj.has("headers") && obj.optJSONObject("headers") == null) {
                return "Tool #${i + 1}: headers ek JSON object hona chahiye"
            }
            if (obj.has("params") && obj.optJSONObject("params") == null) {
                return "Tool #${i + 1}: params ek JSON object hona chahiye"
            }
        }
        Prefs.saveSecret(ctx, Prefs.KEY_CUSTOM_TOOLS, text)
        return null
    }

    private fun paramType(value: JSONObject): String {
        val t = value.optString("type", "STRING").trim().uppercase(Locale.US)
        return when (t) {
            "STRING", "NUMBER", "INTEGER", "BOOLEAN", "ARRAY", "OBJECT" -> t
            else -> "STRING"
        }
    }

    private fun httpToolSchema(params: JSONObject): JSONObject {
        val props = JSONObject()
        val required = JSONArray()
        val keys = params.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val raw = params.opt(key)
            val p = JSONObject()
            var isRequired = false
            val desc: String
            when (raw) {
                is JSONObject -> {
                    val type = paramType(raw)
                    p.put("type", type)
                    desc = raw.optString("description").trim()
                    isRequired = raw.optBoolean("required", false)
                    val en = raw.optJSONArray("enum")
                    if (en != null && en.length() > 0) {
                        val clean = JSONArray()
                        for (j in 0 until en.length()) {
                            val v = en.opt(j)
                            if (v != null) clean.put(v.toString())
                        }
                        if (clean.length() > 0) p.put("enum", clean)
                    }
                }
                is String -> {
                    p.put("type", "STRING")
                    desc = raw
                }
                else -> continue
            }
            p.put("description", desc.ifEmpty { "Value for $key" }.take(300))
            props.put(key, p)
            if (isRequired) required.put(key)
        }
        val schema = JSONObject().put("type", "OBJECT").put("properties", props)
        if (required.length() > 0) schema.put("required", required)
        return schema
    }

    private fun normalizeSchemaType(type: String): String = when (type.trim().lowercase(Locale.US)) {
        "string" -> "STRING"
        "number" -> "NUMBER"
        "integer" -> "INTEGER"
        "boolean" -> "BOOLEAN"
        "array" -> "ARRAY"
        "object" -> "OBJECT"
        else -> "STRING"
    }

    private fun sanitizeSchema(src: JSONObject?): JSONObject {
        if (src == null) return JSONObject().put("type", "OBJECT").put("properties", JSONObject())
        val out = JSONObject()
        val rawType = src.optString("type").trim()
        val type = if (rawType.isBlank()) "OBJECT" else normalizeSchemaType(rawType)
        out.put("type", type)
        val desc = src.optString("description").trim()
        if (desc.isNotEmpty()) out.put("description", desc.take(400))
        if (type == "OBJECT") {
            val propsIn = src.optJSONObject("properties")
            val propsOut = JSONObject()
            if (propsIn != null) {
                val keys = propsIn.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    propsOut.put(k, sanitizeSchema(propsIn.optJSONObject(k)))
                }
            }
            out.put("properties", propsOut)
            val req = src.optJSONArray("required")
            if (req != null && req.length() > 0) {
                val clean = JSONArray()
                for (i in 0 until req.length()) {
                    val name = req.optString(i).trim()
                    if (name.isNotEmpty() && propsOut.has(name)) clean.put(name)
                }
                if (clean.length() > 0) out.put("required", clean)
            }
        } else if (type == "ARRAY") {
            val items = src.optJSONObject("items")
            out.put("items", if (items != null) sanitizeSchema(items) else JSONObject().put("type", "STRING"))
        } else {
            val en = src.optJSONArray("enum")
            if (en != null && en.length() > 0) {
                val clean = JSONArray()
                for (i in 0 until en.length()) {
                    val v = en.opt(i)
                    if (v != null) clean.put(v.toString())
                }
                if (clean.length() > 0) out.put("enum", clean)
            }
        }
        return out
    }

    // ---------- MCP servers ----------

    fun rawMcpServers(ctx: Context): String =
        Prefs.secret(ctx, Prefs.KEY_MCP_SERVERS)

    private fun loadMcpServers(ctx: Context): List<JSONObject> {
        val arr = parseAuthored(Prefs.secret(ctx, Prefs.KEY_MCP_SERVERS), "servers") ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (!obj.optBoolean("enabled", true)) continue
            val name = obj.optString("name").trim()
            val url = obj.optString("url").trim()
            if (name.isEmpty() || url.isEmpty()) continue
            out.add(obj)
        }
        return out
    }

    fun saveMcpServers(ctx: Context, raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) {
            Prefs.saveSecret(ctx, Prefs.KEY_MCP_SERVERS, "")
            Prefs.get(ctx).edit().putString(Prefs.KEY_MCP_TOOLS_CACHE, "[]").apply()
            return null
        }
        val arr = parseAuthored(text, "servers")
            ?: return "Invalid JSON — JSON array ya {\"servers\":[...]} format use karo"
        val names = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: return "Server #${i + 1} object nahi hai"
            val name = obj.optString("name").trim()
            if (name.isEmpty()) return "Server #${i + 1}: name khali hai"
            if (!names.add(name.lowercase(Locale.US))) return "Duplicate server name: $name"
            val url = obj.optString("url").trim()
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                return "Server #${i + 1}: url http:// ya https:// se start hona chahiye"
            }
            if (obj.has("headers") && obj.optJSONObject("headers") == null) {
                return "Server #${i + 1}: headers ek JSON object hona chahiye"
            }
        }
        Prefs.saveSecret(ctx, Prefs.KEY_MCP_SERVERS, text)
        return null
    }

    private fun loadMcpTools(ctx: Context): List<JSONObject> {
        val arr = try {
            JSONArray(Prefs.get(ctx).getString(Prefs.KEY_MCP_TOOLS_CACHE, "[]") ?: "[]")
        } catch (_: Throwable) {
            JSONArray()
        }
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val fn = obj.optString("fnName").trim()
            val server = obj.optString("server").trim()
            val tool = obj.optString("tool").trim()
            if (fn.isEmpty() || server.isEmpty() || tool.isEmpty()) continue
            out.add(obj)
        }
        return out
    }

    fun httpCount(ctx: Context): Int = loadHttpTools(ctx).size
    fun mcpCount(ctx: Context): Int = loadMcpTools(ctx).size

    fun statusText(ctx: Context): String =
        "${httpCount(ctx)} custom HTTP tool · ${mcpCount(ctx)} MCP tool"

    // ---------- Declarations ----------

    fun appendDeclarations(target: JSONArray) {
        val ctx = appCtx(null) ?: return
        try {
            val used = mutableSetOf<String>()
            for (i in 0 until target.length()) {
                val name = target.optJSONObject(i)?.optString("name").orEmpty()
                if (name.isNotEmpty()) used.add(name)
            }
            for (tool in loadHttpTools(ctx)) {
                if (!used.add(tool.fnName)) continue
                val decl = JSONObject()
                    .put("name", tool.fnName)
                    .put("description", "Custom HTTP tool \"${tool.rawName}\": ${tool.description}".take(1000))
                    .put("parameters", httpToolSchema(tool.params))
                target.put(decl)
            }
            for (meta in loadMcpTools(ctx)) {
                val name = meta.optString("fnName").trim()
                if (name.isEmpty() || !used.add(name)) continue
                val server = meta.optString("server").trim()
                val remote = meta.optString("tool").trim()
                val desc = meta.optString("description").trim().ifEmpty { "MCP tool $remote" }
                val decl = JSONObject()
                    .put("name", name)
                    .put("description", "MCP tool $remote from server \"$server\": $desc".take(1000))
                    .put("parameters", sanitizeSchema(meta.optJSONObject("inputSchema")))
                target.put(decl)
            }
        } catch (_: Throwable) {
        }
    }

    fun isDynamicName(name: String): Boolean =
        name.startsWith("custom_") || name.startsWith("mcp_")

    // ---------- Execution ----------

    fun execute(context: Context, name: String, args: JSONObject): JSONObject {
        val ctx = appCtx(context) ?: return fail("App context unavailable")
        return try {
            if (name.startsWith("custom_")) {
                val tool = loadHttpTools(ctx).firstOrNull { it.fnName == name }
                if (tool == null) fail("Custom tool '$name' not found") else runHttpTool(ctx, tool, args)
            } else if (name.startsWith("mcp_")) {
                val meta = loadMcpTools(ctx).firstOrNull { it.optString("fnName") == name }
                if (meta == null) fail("MCP tool '$name' not synced. Settings > Assistant > MCP sync dabao.") else runMcpTool(ctx, meta, args)
            } else {
                fail("Unknown custom tool: $name")
            }
        } catch (t: Throwable) {
            fail("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
        }
    }

    private fun fill(template: String, args: JSONObject, encode: Boolean): String =
        PLACEHOLDER.replace(template) { match ->
            val key = match.groupValues[1]
            val raw = args.opt(key)
            val value = when (raw) {
                null, JSONObject.NULL -> ""
                is JSONObject, is JSONArray -> raw.toString()
                else -> raw.toString()
            }
            if (encode) URLEncoder.encode(value, "UTF-8").replace("+", "%20") else value
        }

    private fun missingRequired(tool: HttpTool, args: JSONObject): String? {
        val keys = tool.params.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val spec = tool.params.optJSONObject(key) ?: continue
            if (!spec.optBoolean("required", false)) continue
            if (args.isNull(key) || args.optString(key).isEmpty()) return key
        }
        return null
    }

    private fun runHttpTool(ctx: Context, tool: HttpTool, args: JSONObject): JSONObject {
        missingRequired(tool, args)?.let {
            UsageStats.record(ctx, "Custom Tool", false)
            return fail("Missing required argument: $it")
        }
        val url = fill(tool.url, args, true)
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            UsageStats.record(ctx, "Custom Tool", false)
            return fail("Invalid URL: $url")
        }
        val builder = Request.Builder().url(url)
        var hasUserAgent = false
        val headerKeys = tool.headers.keys()
        while (headerKeys.hasNext()) {
            val key = headerKeys.next()
            val value = fill(tool.headers.optString(key), args, false)
            builder.header(key, value)
            if (key.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
        }
        if (!hasUserAgent) builder.header("User-Agent", "Nova/2.25 (Android)")
        val method = tool.method.ifBlank { "GET" }.uppercase(Locale.US)
        val bodyText = fill(tool.body, args, false)
        val body = if (method == "GET" || method == "HEAD") null
        else if (bodyText.isEmpty()) "".toRequestBody(JSON)
        else bodyText.toRequestBody(JSON)
        builder.method(method, body)
        client.newCall(builder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            val success = response.isSuccessful
            UsageStats.record(ctx, "Custom Tool", success)
            return if (success) {
                val text = raw.take(4000)
                ok("HTTP ${response.code}" + if (text.isBlank()) "" else "\n$text")
            } else {
                fail("HTTP ${response.code}: ${raw.take(1200)}")
            }
        }
    }

    // ---------- MCP protocol (Streamable HTTP JSON-RPC) ----------

    private data class McpResponse(
        val json: JSONObject?,
        val sessionId: String?,
        val error: String?
    )

    private fun parseSse(raw: String): JSONObject? {
        var last: JSONObject? = null
        val data = StringBuilder()
        fun flush() {
            if (data.isNotEmpty()) {
                val payload = data.toString().trim()
                data.setLength(0)
                if (payload.isNotEmpty()) {
                    try {
                        JSONObject(payload)?.let { last = it }
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        for (line in raw.lineSequence()) {
            if (line.startsWith("data:")) {
                if (data.isNotEmpty()) data.append('\n')
                data.append(line.removePrefix("data:").trim())
            } else if (line.isBlank()) {
                flush()
            }
        }
        flush()
        return last
    }

    private fun mcpHttp(
        url: String,
        headers: JSONObject,
        payload: JSONObject,
        sessionId: String?
    ): McpResponse {
        val builder = Request.Builder().url(url)
        var hasContentType = false
        var hasAccept = false
        var hasUserAgent = false
        val keys = headers.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = headers.optString(key)
            if (key.isEmpty()) continue
            if (key.equals("Content-Type", ignoreCase = true)) hasContentType = true
            if (key.equals("Accept", ignoreCase = true)) hasAccept = true
            if (key.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
            builder.header(key, value)
        }
        if (!hasContentType) builder.header("Content-Type", "application/json; charset=utf-8")
        if (!hasAccept) builder.header("Accept", "application/json, text/event-stream")
        if (!hasUserAgent) builder.header("User-Agent", "Nova/2.25 (Android)")
        if (!sessionId.isNullOrEmpty()) builder.header("Mcp-Session-Id", sessionId)
        builder.post(payload.toString().toRequestBody(JSON))
        mcpClient.newCall(builder.build()).execute().use { response ->
            val newSession = response.header("Mcp-Session-Id")
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                return McpResponse(null, newSession, "HTTP ${response.code}: ${raw.take(400)}")
            }
            if (raw.isBlank()) return McpResponse(null, newSession, null)
            val contentType = response.header("Content-Type").orEmpty()
            val json = if (contentType.contains("text/event-stream", ignoreCase = true) ||
                raw.trimStart().startsWith("data:") || raw.contains("\ndata:")
            ) {
                parseSse(raw)
            } else {
                try {
                    JSONObject(raw)
                } catch (_: Throwable) {
                    null
                }
            }
            if (json == null) return McpResponse(null, newSession, "Invalid MCP response: ${raw.take(300)}")
            return McpResponse(json, newSession, null)
        }
    }

    private fun mcpRpc(
        url: String,
        headers: JSONObject,
        method: String,
        params: JSONObject?,
        sessionId: String?
    ): McpResponse {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", MCP_ID.getAndIncrement())
            .put("method", method)
        if (params != null) payload.put("params", params)
        val response = mcpHttp(url, headers, payload, sessionId)
        if (response.error != null) return response
        val json = response.json ?: return McpResponse(null, response.sessionId, "Empty MCP response")
        val error = json.optJSONObject("error")
        if (error != null) {
            val msg = error.optString("message").ifBlank { error.optString("code").ifBlank { "MCP error" } }
            return McpResponse(json, response.sessionId, msg)
        }
        return McpResponse(json, response.sessionId, null)
    }

    private fun mcpNotify(url: String, headers: JSONObject, sessionId: String?) {
        try {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("method", "notifications/initialized")
            mcpHttp(url, headers, payload, sessionId)
        } catch (_: Throwable) {
        }
    }

    private fun mcpInitSession(url: String, headers: JSONObject): Pair<String?, String?> {
        val params = JSONObject()
            .put("protocolVersion", "2025-03-26")
            .put("capabilities", JSONObject())
            .put(
                "clientInfo",
                JSONObject().put("name", "Nova").put("version", "2.25")
            )
        val res = mcpRpc(url, headers, "initialize", params, null)
        if (res.error != null) return null to res.error
        if (res.json?.optJSONObject("result") == null) return null to "initialize result missing"
        mcpNotify(url, headers, res.sessionId)
        return res.sessionId to null
    }

    fun syncMcp(ctx0: Context?): String {
        val ctx = appCtx(ctx0) ?: return "Context unavailable"
        val servers = loadMcpServers(ctx)
        if (servers.isEmpty()) {
            try {
                Prefs.get(ctx).edit().putString(Prefs.KEY_MCP_TOOLS_CACHE, "[]").apply()
            } catch (_: Throwable) {
            }
            return "Koi enabled MCP server save nahi hai."
        }
        val cache = JSONArray()
        val used = mutableSetOf<String>()
        val errors = mutableListOf<String>()
        var okServers = 0
        for (server in servers) {
            val sname = server.optString("name").trim()
            val url = server.optString("url").trim()
            val headers = server.optJSONObject("headers") ?: JSONObject()
            try {
                val (sessionId, initError) = mcpInitSession(url, headers)
                if (initError != null) {
                    errors.add("$sname: $initError")
                    continue
                }
                val res = mcpRpc(url, headers, "tools/list", JSONObject(), sessionId)
                if (res.error != null) {
                    errors.add("$sname: ${res.error}")
                    continue
                }
                val tools = res.json?.optJSONObject("result")?.optJSONArray("tools") ?: JSONArray()
                okServers++
                for (i in 0 until tools.length()) {
                    val t = tools.optJSONObject(i) ?: continue
                    val remote = t.optString("name").trim()
                    if (remote.isEmpty()) continue
                    val base = ("mcp_" + slug(sname) + "_" + slug(remote)).take(64)
                    val fnName = uniqueFnName(base, used)
                    val schema = t.optJSONObject("inputSchema")
                        ?: JSONObject().put("type", "OBJECT").put("properties", JSONObject())
                    cache.put(
                        JSONObject()
                            .put("fnName", fnName)
                            .put("server", sname)
                            .put("tool", remote)
                            .put("description", t.optString("description").trim().ifEmpty { "MCP tool $remote" }.take(900))
                            .put("inputSchema", schema)
                    )
                }
            } catch (t: Throwable) {
                errors.add("$sname: ${t.message ?: t.javaClass.simpleName}")
            }
        }
        try {
            Prefs.get(ctx).edit().putString(Prefs.KEY_MCP_TOOLS_CACHE, cache.toString()).apply()
        } catch (_: Throwable) {
        }
        val summary = "MCP sync: $okServers/${servers.size} server · ${cache.length()} tools"
        return if (errors.isEmpty()) summary else summary + "\n" + errors.joinToString("\n")
    }

    private fun extractMcpResult(result: JSONObject?): String {
        if (result == null) return ""
        val sb = StringBuilder()
        val content = result.optJSONArray("content")
        if (content != null) {
            for (i in 0 until content.length()) {
                val item = content.optJSONObject(i) ?: continue
                val type = item.optString("type").lowercase(Locale.US)
                when (type) {
                    "text" -> {
                        val text = item.optString("text")
                        if (text.isNotEmpty()) {
                            if (sb.isNotEmpty()) sb.append('\n')
                            sb.append(text)
                        }
                    }
                    "resource" -> {
                        val res = item.optJSONObject("resource")
                        val text = res?.optString("text").orEmpty()
                        val uri = res?.optString("uri").orEmpty()
                        val piece = text.ifEmpty { uri }
                        if (piece.isNotEmpty()) {
                            if (sb.isNotEmpty()) sb.append('\n')
                            sb.append(piece)
                        }
                    }
                    "image", "audio" -> {
                        if (sb.isNotEmpty()) sb.append('\n')
                        sb.append("[${type} content]")
                    }
                    "resource_link" -> {
                        val uri = item.optString("uri")
                        if (uri.isNotEmpty()) {
                            if (sb.isNotEmpty()) sb.append('\n')
                            sb.append(uri)
                        }
                    }
                    else -> {
                        val text = item.optString("text")
                        if (text.isNotEmpty()) {
                            if (sb.isNotEmpty()) sb.append('\n')
                            sb.append(text)
                        }
                    }
                }
            }
        }
        if (sb.isEmpty() && result.has("structuredContent")) {
            sb.append(result.opt("structuredContent").toString())
        }
        return sb.toString().trim().take(4000)
    }

    private fun runMcpTool(ctx: Context, meta: JSONObject, args: JSONObject): JSONObject {
        val serverName = meta.optString("server").trim()
        val server = loadMcpServers(ctx).firstOrNull {
            it.optString("name").trim() == serverName
        } ?: return fail("MCP server '$serverName' configured nahi hai ya disabled hai").also {
            UsageStats.record(ctx, "MCP", false)
        }
        val url = server.optString("url").trim()
        val headers = server.optJSONObject("headers") ?: JSONObject()
        val (sessionId, initError) = mcpInitSession(url, headers)
        if (initError != null) {
            UsageStats.record(ctx, "MCP", false)
            return fail("MCP init failed: $initError")
        }
        val params = JSONObject()
            .put("name", meta.optString("tool").trim())
            .put("arguments", args)
        val res = mcpRpc(url, headers, "tools/call", params, sessionId)
        if (res.error != null) {
            UsageStats.record(ctx, "MCP", false)
            return fail("MCP call failed: ${res.error}")
        }
        val result = res.json?.optJSONObject("result")
        val text = extractMcpResult(result)
        val isError = result?.optBoolean("isError", false) == true
        UsageStats.record(ctx, "MCP", !isError)
        return if (isError) fail(text.ifBlank { "MCP tool returned an error" })
        else ok(text.ifBlank { "Done" })
    }
}
