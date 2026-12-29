package com.nova.live

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

object PluginStoreTool {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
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

    private fun parseArray(raw: String, key: String): JSONArray {
        val text = raw.trim()
        if (text.isEmpty()) return JSONArray()
        return try {
            if (text.startsWith("[")) JSONArray(text)
            else JSONObject(text).optJSONArray(key) ?: JSONArray()
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    private fun upsertByName(existing: JSONArray, incoming: JSONArray): JSONArray {
        var arr = existing
        for (j in 0 until incoming.length()) {
            val add = incoming.optJSONObject(j) ?: continue
            val name = add.optString("name").trim()
            if (name.isEmpty()) continue
            val next = JSONArray()
            var replaced = false
            for (i in 0 until arr.length()) {
                val cur = arr.optJSONObject(i) ?: continue
                if (cur.optString("name").trim().equals(name, ignoreCase = true)) {
                    if (!replaced) {
                        next.put(add)
                        replaced = true
                    }
                } else {
                    next.put(cur)
                }
            }
            if (!replaced) next.put(add)
            arr = next
        }
        return arr
    }

    private fun toolJson(p: PluginStoreCore.Plugin): JSONObject {
        val params = JSONObject()
        for (param in p.params) {
            params.put(
                param.name,
                JSONObject().put("type", param.type).put("description", param.description).put("required", param.required)
            )
        }
        val headers = JSONObject()
        for ((k, v) in p.headers) headers.put(k, v)
        return JSONObject()
            .put("name", p.name)
            .put("description", p.description)
            .put("method", p.method)
            .put("url", p.url)
            .put("headers", headers)
            .put("params", params)
            .put("body", p.body)
    }

    private fun serverJson(p: PluginStoreCore.Plugin): JSONObject = JSONObject()
        .put("name", p.name)
        .put("url", p.url)
        .put("headers", JSONObject())
        .put("enabled", true)
        .put("description", p.description)

    private fun pluginJson(p: PluginStoreCore.Plugin): JSONObject {
        val arr = JSONArray()
        for (param in p.params) {
            arr.put(
                JSONObject().put("name", param.name).put("type", param.type)
                    .put("description", param.description).put("required", param.required)
            )
        }
        return JSONObject()
            .put("id", p.id)
            .put("name", p.name)
            .put("category", p.category)
            .put("type", p.type)
            .put("description", p.description)
            .put("url", p.url)
            .put("method", p.method)
            .put("params", arr)
            .put("note", p.note)
            .put("author", p.author)
            .put("version", p.version)
    }

    private fun installedTools(ctx: Context): List<Pair<String, String>> {
        val arr = parseArray(CustomTools.rawCustomTools(ctx), "tools")
        val out = mutableListOf<Pair<String, String>>()
        val used = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawName = o.optString("name").trim()
            if (rawName.isEmpty()) continue
            val s = PluginStoreCore.slug(rawName)
            val base = (if (s.startsWith(PluginStoreCore.CUSTOM_PREFIX)) s else PluginStoreCore.CUSTOM_PREFIX + s).take(64)
            var cand = base
            var n = 2
            while (!used.add(cand)) {
                val suffix = "_$n"
                cand = base.take(64 - suffix.length) + suffix
                n++
            }
            out.add(rawName to cand)
        }
        return out
    }

    private fun installedServers(ctx: Context): List<Pair<String, String>> {
        val arr = parseArray(CustomTools.rawMcpServers(ctx), "servers")
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            if (name.isNotEmpty()) out.add(name to o.optString("url").trim())
        }
        return out
    }

    private fun isInstalled(ctx: Context, p: PluginStoreCore.Plugin): Boolean =
        if (p.type == "mcp") installedServers(ctx).any { it.first.equals(p.name, ignoreCase = true) || it.second == p.url }
        else installedTools(ctx).any { PluginStoreCore.matchesInstalledName(p, it.first) }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        return try {
            when (action) {
                "list", "catalog", "browse", "plugins" -> list(ctx, args)
                "search", "find" -> search(ctx, args)
                "categories", "cats" -> categories()
                "info", "show", "detail", "details" -> info(ctx, args)
                "install", "add", "enable" -> install(ctx, args)
                "installed", "mine", "my" -> installedAction(ctx)
                "uninstall", "remove", "delete", "uninstall_plugin" -> uninstall(ctx, args)
                "export", "backup" -> export(ctx)
                "import", "restore" -> importAction(ctx, args)
                "status", "stats" -> status(ctx)
                else -> fail("Unknown plugin_store action: $action. ${PluginStoreCore.helpText()}")
            }
        } catch (t: Throwable) {
            fail("Plugin store failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun list(ctx: Context, args: JSONObject): JSONObject {
        val cat = args.optString("category").trim()
        val q = args.optString("query").trim().ifEmpty { args.optString("q").trim() }
        val limit = args.optInt("limit", 20).coerceIn(1, PluginStoreCore.CATALOG.size + 5)
        val catFiltered = PluginStoreCore.filterByCategory(cat)
        val searchIds = if (q.isEmpty()) null else PluginStoreCore.search(q).map { it.id }.toSet()
        val results = catFiltered.filter { searchIds == null || it.id in searchIds }
        if (results.isEmpty()) {
            return ok("Koi plugin match nahi hua" + (if (cat.isNotBlank()) " (category=$cat)" else "") + (if (q.isNotBlank()) " (query=$q)" else "") + ".\nCategories: ${PluginStoreCore.categories().joinToString(", ")}.\nSab dekhne ke liye: plugin_store action=list") {
                put("count", 0)
                put("plugins", JSONArray())
            }
        }
        val shown = results.take(limit)
        val lines = mutableListOf<String>()
        lines.add("Plugin store (${results.size} plugin(s)" + (if (cat.isNotBlank()) ", category=$cat" else "") + (if (q.isNotBlank()) ", query=$q" else "") + ", ${shown.size} shown):")
        val arr = JSONArray()
        for ((i, p) in shown.withIndex()) {
            val flag = if (isInstalled(ctx, p)) " [installed]" else ""
            lines.add("${i + 1}. [${p.id}] ${p.name}$flag — ${p.category} · ${p.type} — ${p.description}")
            arr.put(pluginJson(p))
        }
        lines.add("Install: plugin_store action=install id=<id>. Detail: plugin_store action=info id=<id>.")
        return ok(lines.joinToString("\n")) {
            put("count", results.size)
            put("plugins", arr)
        }
    }

    private fun search(ctx: Context, args: JSONObject): JSONObject {
        val q = provided(args, "query", "q", "text")
        if (q.isEmpty()) return fail("Kya dhundo? query=... do (jaise query=weather ya query=mcp).")
        return list(ctx, JSONObject(args.toString()).put("query", q).put("category", ""))
    }

    private fun categories(): JSONObject {
        val cats = PluginStoreCore.categories()
        val lines = mutableListOf<String>()
        lines.add("Plugin store categories (${cats.size}): ${cats.joinToString(", ")}")
        for (c in cats) {
            val n = PluginStoreCore.CATALOG.count { it.category == c }
            lines.add("- $c ($n)")
        }
        return ok(lines.joinToString("\n")) {
            put("categories", JSONArray().also { a -> cats.forEach { a.put(it) } })
        }
    }

    private fun info(ctx: Context, args: JSONObject): JSONObject {
        val id = provided(args, "id", "plugin", "name", "plugin_id")
        if (id.isEmpty()) return fail("Plugin id do: plugin_store action=info id=weather")
        val p = PluginStoreCore.byId(id) ?: return fail("Plugin '$id' catalog me nahi mila. 'plugin_store action=list' se ids dekho.")
        val lines = mutableListOf<String>()
        lines.add("${p.name} [${p.id}] — ${p.category} · ${p.type} · v${p.version} by ${p.author}")
        lines.add(p.description)
        lines.add("URL: ${p.url}" + (if (p.type == "http") " (${p.method})" else ""))
        if (p.params.isNotEmpty()) {
            lines.add("Args (${p.params.size}):")
            for (param in p.params) {
                lines.add("- ${param.name} (${param.type}${if (param.required) ", required" else ", optional"}): ${param.description}")
            }
        } else if (p.type == "http") {
            lines.add("Args: koi nahi")
        }
        if (p.note.isNotBlank()) lines.add("Note: ${p.note}")
        lines.add("Status: ${if (isInstalled(ctx, p)) "installed" else "not installed"}")
        lines.add(if (p.type == "mcp") "Install: plugin_store action=install id=${p.id} (MCP server add hoga aur sync chalega)."
        else "Install: plugin_store action=install id=${p.id} (tool '${PluginStoreCore.fnNameFor(p.name)}' add hoga).")
        return ok(lines.joinToString("\n")) {
            put("plugin", pluginJson(p))
            put("installed", isInstalled(ctx, p))
        }
    }

    private fun install(ctx: Context, args: JSONObject): JSONObject {
        val id = provided(args, "id", "plugin", "name", "plugin_id")
        if (id.isEmpty()) return fail("Kis plugin ko install karna hai? id do — 'plugin_store action=list' se ids dekho.")
        val p = PluginStoreCore.byId(id) ?: return fail("Plugin '$id' catalog me nahi mila. 'plugin_store action=list' se available plugins dekho.")
        if (p.type == "mcp") {
            val servers = parseArray(CustomTools.rawMcpServers(ctx), "servers")
            val merged = upsertByName(servers, JSONArray().put(serverJson(p)))
            val err = CustomTools.saveMcpServers(ctx, merged.toString())
            if (err != null) return fail("MCP server install fail: $err")
            val sync = try {
                CustomTools.syncMcp(ctx)
            } catch (t: Throwable) {
                "MCP sync fail: ${t.message ?: t.javaClass.simpleName}"
            }
            return ok(
                "Plugin installed: ${p.name} (MCP server).\n" +
                    (if (p.note.isNotBlank()) "${p.note}\n" else "") + sync
            ) {
                put("id", p.id)
                put("type", "mcp")
                put("name", p.name)
                put("url", p.url)
                put("installed", true)
                put("sync", sync)
            }
        }
        val tools = parseArray(CustomTools.rawCustomTools(ctx), "tools")
        val merged = upsertByName(tools, JSONArray().put(toolJson(p)))
        val err = CustomTools.saveCustomTools(ctx, merged.toString())
        if (err != null) return fail("Plugin install fail: $err")
        val fn = PluginStoreCore.fnNameFor(p.name)
        val argsText = if (p.params.isEmpty()) "koi arg nahi" else p.params.joinToString(", ") { "${it.name} (${it.type})" }
        return ok(
            "Plugin installed: ${p.name} — custom HTTP tool '$fn' add ho gaya.\n" +
                "Use: \"$fn\" tool call karo (args: $argsText).\n" +
                "Tip: custom tools Nova ke tool list me turant aa jate hain; agar chat me na dikhe to app ek baar reopen karo."
        ) {
            put("id", p.id)
            put("type", "http")
            put("name", p.name)
            put("tool", fn)
            put("installed", true)
        }
    }

    private fun installedAction(ctx: Context): JSONObject {
        val tools = installedTools(ctx)
        val servers = installedServers(ctx)
        val lines = mutableListOf<String>()
        lines.add("Installed custom HTTP tools (${tools.size}):")
        if (tools.isEmpty()) lines.add("- koi nahi (plugin_store action=list se install karo)")
        for ((raw, fn) in tools) lines.add("- $raw → tool '$fn'")
        lines.add("Installed MCP servers (${servers.size}):")
        if (servers.isEmpty()) lines.add("- koi nahi")
        for ((name, url) in servers) lines.add("- $name → $url")
        lines.add("MCP tools synced: ${CustomTools.mcpCount(ctx)} · Total custom tools: ${CustomTools.httpCount(ctx)}")
        return ok(lines.joinToString("\n")) {
            put("custom_tools", JSONArray().also { a -> tools.forEach { a.put(JSONObject().put("name", it.first).put("tool", it.second)) } })
            put("mcp_servers", JSONArray().also { a -> servers.forEach { a.put(JSONObject().put("name", it.first).put("url", it.second)) } })
        }
    }

    private fun uninstall(ctx: Context, args: JSONObject): JSONObject {
        val target = provided(args, "name", "tool", "plugin", "id", "plugin_id")
        if (target.isEmpty()) return fail("Kis plugin/tool ko uninstall karna hai? name=<installed tool ya server ka naam ya id> do. 'plugin_store action=installed' se list dekho.")
        val plugin = PluginStoreCore.byId(target) ?: PluginStoreCore.findPluginForInstalledName(target)
        val removedTools = mutableListOf<String>()
        val toolsArr = parseArray(CustomTools.rawCustomTools(ctx), "tools")
        val keptTools = JSONArray()
        for (i in 0 until toolsArr.length()) {
            val o = toolsArr.optJSONObject(i) ?: continue
            val rawName = o.optString("name").trim()
            val fn = PluginStoreCore.fnNameFor(rawName)
            val match = rawName.equals(target, ignoreCase = true) || fn.equals(target, ignoreCase = true) ||
                PluginStoreCore.slug(rawName) == PluginStoreCore.slug(target) ||
                (plugin != null && plugin.type == "http" && PluginStoreCore.matchesInstalledName(plugin, rawName))
            if (match) removedTools.add(rawName) else keptTools.put(o)
        }
        if (removedTools.isNotEmpty()) {
            val err = CustomTools.saveCustomTools(ctx, if (keptTools.length() == 0) "" else keptTools.toString())
            if (err != null) return fail("Custom tool remove fail: $err")
        }
        val removedServers = mutableListOf<String>()
        val serversArr = parseArray(CustomTools.rawMcpServers(ctx), "servers")
        val keptServers = JSONArray()
        for (i in 0 until serversArr.length()) {
            val o = serversArr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            val url = o.optString("url").trim()
            val match = name.equals(target, ignoreCase = true) ||
                (plugin != null && plugin.type == "mcp" && (name.equals(plugin.name, ignoreCase = true) || url == plugin.url)) ||
                (url.isNotEmpty() && url == target)
            if (match) removedServers.add(name) else keptServers.put(o)
        }
        if (removedServers.isNotEmpty()) {
            val err = CustomTools.saveMcpServers(ctx, if (keptServers.length() == 0) "" else keptServers.toString())
            if (err != null) return fail("MCP server remove fail: $err")
        }
        if (removedTools.isEmpty() && removedServers.isEmpty()) {
            val t = installedTools(ctx).map { it.first } + installedServers(ctx).map { it.first }
            return fail("'$target' installed tools/servers me nahi mila." + if (t.isNotEmpty()) "\nInstalled: ${t.joinToString(", ")}" else "\nKuch bhi installed nahi hai.")
        }
        val parts = mutableListOf<String>()
        if (removedTools.isNotEmpty()) parts.add("custom tool(s): ${removedTools.joinToString(", ")}")
        if (removedServers.isNotEmpty()) parts.add("MCP server(s): ${removedServers.joinToString(", ")}")
        val syncNote = if (removedServers.isNotEmpty()) {
            "\n" + try { CustomTools.syncMcp(ctx) } catch (t: Throwable) { "MCP sync fail: ${t.message ?: t.javaClass.simpleName}" }
        } else ""
        return ok("Uninstall ho gaya — ${parts.joinToString(" · ")}.$syncNote") {
            put("removed_tools", JSONArray().also { a -> removedTools.forEach { a.put(it) } })
            put("removed_servers", JSONArray().also { a -> removedServers.forEach { a.put(it) } })
        }
    }

    private fun export(ctx: Context): JSONObject {
        val tools = parseArray(CustomTools.rawCustomTools(ctx), "tools")
        val servers = parseArray(CustomTools.rawMcpServers(ctx), "servers")
        val out = JSONObject()
            .put("version", 1)
            .put("exported_at", System.currentTimeMillis())
            .put("tools", tools)
            .put("servers", servers)
        val text = out.toString()
        return ok(
            "Plugin export (${tools.length()} custom tools, ${servers.length()} MCP servers) — is JSON ko sambhal ke rakho, import ke liye plugin_store action=import data=... me paste kar sakte ho:\n$text"
        ) {
            put("tools", tools.length())
            put("servers", servers.length())
            put("data", text)
        }
    }

    private fun fetchText(url: String): String? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        return try {
            val req = Request.Builder().url(url).header("User-Agent", "Nova/2.53 (Android)").get().build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                val body = r.body?.string().orEmpty()
                if (body.length > 500_000) body.take(500_000) else body
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun importAction(ctx: Context, args: JSONObject): JSONObject {
        val canUrl = args.optString("url").trim()
        var text = provided(args, "data", "json", "content", "payload")
        if (text.isEmpty() && canUrl.isNotEmpty()) {
            text = fetchText(canUrl) ?: return fail("Import URL se JSON fetch nahi hua: $canUrl (URL public http/https JSON hona chahiye).")
        }
        if (text.isEmpty()) {
            return fail("Import ke liye data=<JSON> ya url=<https://...json> do. Format: {\"tools\":[...],\"servers\":[...]} (ya sirf tools ka array).")
        }
        val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val newTools = JSONArray()
        val newServers = JSONArray()
        try {
            if (clean.startsWith("[")) {
                val arr = JSONArray(clean)
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { newTools.put(it) }
            } else {
                val root = JSONObject(clean)
                if (root.has("tools") || root.has("servers")) {
                    val t = root.optJSONArray("tools") ?: JSONArray()
                    for (i in 0 until t.length()) t.optJSONObject(i)?.let { newTools.put(it) }
                    val s = root.optJSONArray("servers") ?: JSONArray()
                    for (i in 0 until s.length()) s.optJSONObject(i)?.let { newServers.put(it) }
                } else if (root.optString("url").trim().isNotEmpty() && root.optString("name").trim().isNotEmpty()) {
                    val type = root.optString("type").trim().lowercase(Locale.ROOT)
                    val looksHttp = root.has("params") || root.has("method") || root.has("body") || type == "http" || type == "custom_http"
                    val looksMcp = type == "mcp" || root.has("enabled") && !looksHttp
                    if (looksMcp && !looksHttp) {
                        newServers.put(
                            JSONObject().put("name", root.optString("name").trim())
                                .put("url", root.optString("url").trim())
                                .put("headers", root.optJSONObject("headers") ?: JSONObject())
                                .put("enabled", root.optBoolean("enabled", true))
                        )
                    } else {
                        newTools.put(root)
                    }
                } else {
                    return fail("Import JSON me 'tools' ya 'servers' array nahi mila (aur ye single tool/server object bhi nahi lag raha). Format: {\"tools\":[...],\"servers\":[...]}")
                }
            }
        } catch (t: Throwable) {
            return fail("Import JSON invalid hai: ${t.message ?: t.javaClass.simpleName}")
        }
        if (newTools.length() == 0 && newServers.length() == 0) {
            return fail("Import JSON me koi tool ya server nahi mila.")
        }
        if (newTools.length() > 100) return fail("Ek baar me max 100 custom tools import kar sakte ho (ye ${newTools.length()} hain).")
        if (newServers.length() > 50) return fail("Ek baar me max 50 MCP servers import kar sakte ho (ye ${newServers.length()} hain).")
        if (newTools.length() > 0) {
            val merged = upsertByName(parseArray(CustomTools.rawCustomTools(ctx), "tools"), newTools)
            val err = CustomTools.saveCustomTools(ctx, merged.toString())
            if (err != null) return fail("Import fail (tools): $err")
        }
        if (newServers.length() > 0) {
            val merged = upsertByName(parseArray(CustomTools.rawMcpServers(ctx), "servers"), newServers)
            val err = CustomTools.saveMcpServers(ctx, merged.toString())
            if (err != null) {
                return fail("Import fail (servers): $err" + if (newTools.length() > 0) "\nNote: ${newTools.length()} custom tools import ho chuke the." else "")
            }
        }
        var syncNote = ""
        if (newServers.length() > 0) {
            syncNote = "\n" + try {
                CustomTools.syncMcp(ctx)
            } catch (t: Throwable) {
                "MCP sync fail: ${t.message ?: t.javaClass.simpleName}"
            }
        }
        return ok("Import ho gaya: ${newTools.length()} custom tool(s) aur ${newServers.length()} MCP server(s).$syncNote") {
            put("tools", newTools.length())
            put("servers", newServers.length())
        }
    }

    private fun status(ctx: Context): JSONObject {
        val tools = installedTools(ctx)
        val servers = installedServers(ctx)
        val catalogHttp = PluginStoreCore.CATALOG.count { it.type == "http" }
        val catalogMcp = PluginStoreCore.CATALOG.count { it.type == "mcp" }
        val lines = mutableListOf<String>()
        lines.add("Plugin store: ${PluginStoreCore.CATALOG.size} catalog plugins ($catalogHttp HTTP tools, $catalogMcp MCP servers)")
        lines.add("Installed: ${tools.size} custom HTTP tool(s) · ${servers.size} MCP server(s) · ${CustomTools.mcpCount(ctx)} MCP tool(s) synced")
        val installedIds = PluginStoreCore.CATALOG.filter { isInstalled(ctx, it) }.map { it.id }
        if (installedIds.isNotEmpty()) lines.add("Catalog plugins installed: ${installedIds.joinToString(", ")}")
        lines.add("Categories: ${PluginStoreCore.categories().joinToString(", ")}")
        lines.add(PluginStoreCore.helpText())
        return ok(lines.joinToString("\n")) {
            put("catalog", PluginStoreCore.CATALOG.size)
            put("custom_tools", tools.size)
            put("mcp_servers", servers.size)
            put("mcp_tools", CustomTools.mcpCount(ctx))
        }
    }
}
