package com.nova.live

import android.content.Context
import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

object GitHubTool {

    private const val API = "https://api.github.com"
    private const val TOKEN_NAME = "github_token"
    private const val UA = "Nova/2.53 (Android)"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .build()
    }

    private val logClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    private data class Resp(
        val code: Int,
        val body: String,
        val link: String,
        val bytes: ByteArray? = null
    )

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun token(ctx: Context): String = SecureStore.get(ctx, TOKEN_NAME)?.trim().orEmpty()

    private fun baseRequest(url: String, tok: String, accept: String): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("User-Agent", UA)
            .header("X-GitHub-Api-Version", "2022-11-28")
        if (tok.isNotEmpty()) builder.header("Authorization", "Bearer $tok")
        return builder
    }

    private fun get(ctx: Context, url: String): Resp {
        val request = baseRequest(url, token(ctx), "application/vnd.github+json").build()
        client.newCall(request).execute().use { r ->
            return Resp(r.code, r.body?.string().orEmpty(), r.header("Link").orEmpty())
        }
    }

    private fun getRaw(ctx: Context, url: String): Resp {
        val request = baseRequest(url, token(ctx), "application/vnd.github+json").build()
        logClient.newCall(request).execute().use { r ->
            return Resp(r.code, "", r.header("Link").orEmpty(), r.body?.bytes() ?: ByteArray(0))
        }
    }

    private fun apiError(resp: Resp, what: String = "GitHub"): String {
        val msg = try {
            JSONObject(resp.body).optString("message").trim()
        } catch (_: Throwable) {
            ""
        }
        return when (resp.code) {
            401 -> "$what: GitHub token invalid ya expire ho gaya (401). github action=set_token se naya token set karo."
            403 -> if (resp.body.contains("rate limit", ignoreCase = true)) {
                "$what: GitHub rate limit khatam (403). Thodi der baad try karo, ya github action=set_token token=ghp_... se token set karo (5000 req/hr)."
            } else {
                "$what: GitHub access denied (403)" + if (msg.isNotEmpty()) " — $msg" else "."
            }
            404 -> "$what: Repo ya cheez nahi mili (404). Private repo ho to token set karo: github action=set_token token=ghp_... ."
            422 -> "$what: GitHub request valid nahi (422)" + if (msg.isNotEmpty()) " — $msg" else "."
            else -> "$what: GitHub error HTTP ${resp.code}" + if (msg.isNotEmpty()) " — $msg" else "."
        }
    }

    private fun repoHelp(): String =
        "Repo ka format owner/name ya GitHub URL do (jaise manavharpal309/Nova-ai ya https://github.com/manavharpal309/Nova-ai)."

    private fun repoArg(args: JSONObject): GitHubCore.RepoRef? {
        val raw = args.optString("repo").trim().ifEmpty {
            val owner = args.optString("owner").trim()
            val name = args.optString("name").trim()
            if (owner.isNotEmpty() && name.isNotEmpty()) "$owner/$name" else ""
        }
        return GitHubCore.parseRepo(raw)
    }

    private fun shortDate(raw: String): String =
        raw.trim().take(16).replace('T', ' ')

    private fun firstLine(raw: String): String =
        raw.lineSequence().firstOrNull()?.trim().orEmpty().let { if (it.length <= 120) it else it.take(117) + "..." }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }
        return try {
            when (action) {
                "repo", "info", "overview", "about" -> repo(ctx, args)
                "issues", "issue" -> issues(ctx, args)
                "prs", "pr", "pulls", "pull_requests" -> prs(ctx, args)
                "commits", "commit", "log" -> commits(ctx, args)
                "actions", "runs", "workflows", "ci" -> actions(ctx, args)
                "build_fail", "build-fail", "failure", "failed_build", "build" -> buildFail(ctx, args)
                "release_notes", "release-notes", "changelog", "notes" -> releaseNotes(ctx, args)
                "digest", "summary" -> digest(ctx, args)
                "repo_summary", "repo-summary", "reposummary", "summarize_repo", "project_summary" -> repoSummary(ctx, args)
                "code_search", "code-search", "codesearch", "search_code", "search" -> codeSearch(ctx, args)
                "set_token", "set-token", "token", "login", "configure" -> setToken(ctx, args)
                "clear_token", "clear-token", "logout", "remove_token" -> clearToken(ctx)
                "status", "rate", "rate_limit" -> status(ctx)
                else -> fail("Unknown github action: $action. Use repo, issues, prs, commits, actions, build_fail, release_notes, digest, repo_summary, code_search, set_token, clear_token or status.")
            }
        } catch (t: Throwable) {
            fail("GitHub failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun repo(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val r = get(ctx, "$API/repos/${repo.owner}/${repo.name}")
        if (r.code != 200) return fail(apiError(r, "Repo"))
        val j = JSONObject(r.body)
        val license = j.optJSONObject("license")?.let {
            it.optString("spdx_id").ifEmpty { it.optString("name") }
        }.orEmpty()
        val lines = mutableListOf<String>()
        lines.add(j.optString("full_name").ifEmpty { repo.slug } + " (" + (if (j.optBoolean("private")) "private" else "public") + ")")
        val desc = j.optString("description").trim()
        if (desc.isNotEmpty()) lines.add("Description: $desc")
        lines.add(
            "Stars: ${j.optInt("stargazers_count")} · Forks: ${j.optInt("forks_count")} · " +
                "Open issues: ${j.optInt("open_issues_count")} · Watchers: ${j.optInt("subscribers_count")}"
        )
        val meta = mutableListOf<String>()
        j.optString("language").trim().takeIf { it.isNotEmpty() }?.let { meta.add("Language: $it") }
        license.takeIf { it.isNotEmpty() }?.let { meta.add("License: $it") }
        meta.add("Default branch: ${j.optString("default_branch").ifEmpty { "-" }}")
        lines.add(meta.joinToString(" · "))
        lines.add("Pushed: ${shortDate(j.optString("pushed_at")).ifEmpty { "-" }} · Updated: ${shortDate(j.optString("updated_at")).ifEmpty { "-" }}")
        lines.add("URL: ${j.optString("html_url")}")
        return ok(lines.joinToString("\n")) {
            put("repo", j.optString("full_name"))
            put("private", j.optBoolean("private"))
            put("stars", j.optInt("stargazers_count"))
            put("forks", j.optInt("forks_count"))
            put("open_issues", j.optInt("open_issues_count"))
            put("default_branch", j.optString("default_branch"))
            put("url", j.optString("html_url"))
        }
    }

    private fun issues(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val state = args.optString("state").trim().lowercase(Locale.ROOT).let {
            if (it == "open" || it == "closed" || it == "all") it else "open"
        }
        val limit = args.optInt("limit", 10).coerceIn(1, 30)
        val includePrs = args.optBoolean("include_prs", false)
        val fetch = if (includePrs) limit else (limit * 2 + 10).coerceAtMost(100)
        val r = get(ctx, "$API/repos/${repo.owner}/${repo.name}/issues?state=$state&per_page=$fetch&sort=updated&direction=desc")
        if (r.code != 200) return fail(apiError(r, "Issues"))
        val arr = JSONArray(r.body)
        val items = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val isPr = o.has("pull_request") && !o.isNull("pull_request")
            if (isPr && !includePrs) continue
            items.add(o)
            if (items.size >= limit) break
        }
        val out = JSONArray()
        val lines = mutableListOf<String>()
        for (o in items) {
            val num = o.optInt("number")
            val title = o.optString("title").trim()
            val labels = mutableListOf<String>()
            o.optJSONArray("labels")?.let { la ->
                for (i in 0 until la.length()) {
                    la.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { labels.add(it) }
                }
            }
            val user = o.optJSONObject("user")?.optString("login").orEmpty()
            val stateStr = o.optString("state")
            val comments = o.optInt("comments")
            val updated = shortDate(o.optString("updated_at"))
            val url = o.optString("html_url")
            val parts = mutableListOf("#$num $title")
            if (labels.isNotEmpty()) parts.add("[" + labels.joinToString(", ") + "]")
            if (user.isNotEmpty()) parts.add("by $user")
            parts.add("$comments comments")
            parts.add("updated $updated")
            if (includePrs && o.has("pull_request")) parts.add("PR")
            lines.add(parts.joinToString(" · "))
            if (url.isNotEmpty()) lines.add("  $url")
            out.put(JSONObject().put("number", num).put("title", title).put("state", stateStr)
                .put("user", user).put("labels", JSONArray(labels)).put("comments", comments)
                .put("updated_at", o.optString("updated_at")).put("url", url)
                .put("is_pr", o.has("pull_request") && !o.isNull("pull_request")))
        }
        if (items.isEmpty()) {
            return ok("${repo.slug}: koi $state issue nahi mila.") {
                put("count", 0)
                put("items", JSONArray())
            }
        }
        return ok("Issues in ${repo.slug} ($state, ${items.size} shown):\n" + lines.joinToString("\n")) {
            put("count", items.size)
            put("items", out)
        }
    }

    private fun prs(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val state = args.optString("state").trim().lowercase(Locale.ROOT).let {
            if (it == "open" || it == "closed" || it == "all") it else "open"
        }
        val limit = args.optInt("limit", 10).coerceIn(1, 30)
        val r = get(ctx, "$API/repos/${repo.owner}/${repo.name}/pulls?state=$state&per_page=$limit&sort=updated&direction=desc")
        if (r.code != 200) return fail(apiError(r, "PRs"))
        val arr = JSONArray(r.body)
        if (arr.length() == 0) {
            return ok("${repo.slug}: koi $state pull request nahi mila.") {
                put("count", 0)
                put("pulls", JSONArray())
            }
        }
        val lines = mutableListOf<String>()
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val num = o.optInt("number")
            val title = o.optString("title").trim()
            val user = o.optJSONObject("user")?.optString("login").orEmpty()
            val head = o.optJSONObject("head")?.optString("ref").orEmpty()
            val base = o.optJSONObject("base")?.optString("ref").orEmpty()
            val draft = o.optBoolean("draft")
            val labels = mutableListOf<String>()
            o.optJSONArray("labels")?.let { la ->
                for (k in 0 until la.length()) {
                    la.optJSONObject(k)?.optString("name")?.takeIf { it.isNotBlank() }?.let { labels.add(it) }
                }
            }
            val url = o.optString("html_url")
            val parts = mutableListOf("#$num $title")
            if (labels.isNotEmpty()) parts.add("[" + labels.joinToString(", ") + "]")
            if (user.isNotEmpty()) parts.add("by $user")
            if (head.isNotEmpty() || base.isNotEmpty()) parts.add("$head → $base")
            if (draft) parts.add("draft")
            parts.add("updated ${shortDate(o.optString("updated_at"))}")
            lines.add(parts.joinToString(" · "))
            if (url.isNotEmpty()) lines.add("  $url")
            out.put(JSONObject().put("number", num).put("title", title).put("user", user)
                .put("head", head).put("base", base).put("draft", draft)
                .put("labels", JSONArray(labels)).put("state", o.optString("state"))
                .put("updated_at", o.optString("updated_at")).put("url", url))
        }
        return ok("Pull requests in ${repo.slug} ($state, ${arr.length()} shown):\n" + lines.joinToString("\n")) {
            put("count", arr.length())
            put("pulls", out)
        }
    }

    private fun commits(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val limit = args.optInt("limit", 10).coerceIn(1, 30)
        val ref = args.optString("branch").trim().ifEmpty { args.optString("ref").trim() }
        val url = "$API/repos/${repo.owner}/${repo.name}/commits?per_page=$limit" +
            if (ref.isNotEmpty()) "&sha=${Uri.encode(ref)}" else ""
        val r = get(ctx, url)
        if (r.code != 200) return fail(apiError(r, "Commits"))
        val arr = JSONArray(r.body)
        if (arr.length() == 0) {
            return ok("${repo.slug}${if (ref.isNotEmpty()) " ($ref)" else ""}: koi commit nahi mila.") {
                put("count", 0)
                put("commits", JSONArray())
            }
        }
        val lines = mutableListOf<String>()
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sha = o.optString("sha").take(7)
            val commit = o.optJSONObject("commit")
            val msg = firstLine(commit?.optString("message").orEmpty())
            val authorObj = commit?.optJSONObject("author")
            val author = o.optJSONObject("author")?.optString("login").orEmpty()
                .ifEmpty { authorObj?.optString("name").orEmpty() }
            val date = authorObj?.optString("date").orEmpty()
            val urlHtml = o.optString("html_url")
            lines.add("$sha $msg" + (if (author.isNotEmpty()) " — $author" else "") + (if (date.isNotEmpty()) " · ${shortDate(date)}" else ""))
            if (urlHtml.isNotEmpty()) lines.add("  $urlHtml")
            out.put(JSONObject().put("sha", o.optString("sha")).put("short_sha", sha).put("message", msg)
                .put("author", author).put("date", date).put("url", urlHtml))
        }
        return ok("Commits in ${repo.slug} (${if (ref.isNotEmpty()) "$ref, " else ""}latest ${arr.length()}):\n" + lines.joinToString("\n")) {
            put("count", arr.length())
            put("commits", out)
        }
    }

    private fun actions(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val limit = args.optInt("limit", 5).coerceIn(1, 20)
        val branch = args.optString("branch").trim()
        val url = "$API/repos/${repo.owner}/${repo.name}/actions/runs?per_page=$limit" +
            if (branch.isNotEmpty()) "&branch=${Uri.encode(branch)}" else ""
        val r = get(ctx, url)
        if (r.code != 200) return fail(apiError(r, "Actions"))
        val runs = JSONObject(r.body).optJSONArray("workflow_runs")
        if (runs == null || runs.length() == 0) {
            return ok("${repo.slug}${if (branch.isNotEmpty()) " ($branch)" else ""}: koi GitHub Actions workflow run nahi mila.") {
                put("count", 0)
                put("runs", JSONArray())
            }
        }
        val lines = mutableListOf<String>()
        val out = JSONArray()
        for (i in 0 until runs.length()) {
            val o = runs.optJSONObject(i) ?: continue
            val id = o.optLong("id")
            val name = o.optString("name").trim().ifEmpty { "Workflow" }
            val runNumber = o.optInt("run_number")
            val status = o.optString("status")
            val conclusion = o.optString("conclusion").let { if (it.isBlank() || it == "null") "-" else it }
            val headBranch = o.optString("head_branch")
            val event = o.optString("event")
            val createdAt = shortDate(o.optString("created_at"))
            val urlHtml = o.optString("html_url")
            lines.add("[$conclusion] $name #$runNumber (branch $headBranch, $event) · run_id $id · $status · $createdAt")
            if (urlHtml.isNotEmpty()) lines.add("  $urlHtml")
            out.put(JSONObject().put("id", id).put("name", name).put("run_number", runNumber)
                .put("status", status).put("conclusion", conclusion).put("branch", headBranch)
                .put("event", event).put("created_at", o.optString("created_at")).put("url", urlHtml))
        }
        return ok("Workflow runs in ${repo.slug} (latest ${runs.length()}):\n" + lines.joinToString("\n")) {
            put("count", runs.length())
            put("runs", out)
        }
    }

    private fun buildFail(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val runIdArg = args.optLong("run_id", 0L)
        val runObj: JSONObject
        if (runIdArg > 0L) {
            val r = get(ctx, "$API/repos/${repo.owner}/${repo.name}/actions/runs/$runIdArg")
            if (r.code != 200) return fail(apiError(r, "Run"))
            runObj = JSONObject(r.body)
        } else {
            val branch = args.optString("branch").trim()
            val url = "$API/repos/${repo.owner}/${repo.name}/actions/runs?status=failure&per_page=1" +
                if (branch.isNotEmpty()) "&branch=${Uri.encode(branch)}" else ""
            val r = get(ctx, url)
            if (r.code != 200) return fail(apiError(r, "Failed runs"))
            val runs = JSONObject(r.body).optJSONArray("workflow_runs")
            if (runs == null || runs.length() == 0) {
                return ok("${repo.slug}${if (branch.isNotEmpty()) " ($branch)" else ""}: koi failed workflow run nahi mila — latest runs green lag rahe hain.") {
                    put("found", false)
                }
            }
            runObj = runs.getJSONObject(0)
        }

        val runId = runObj.optLong("id")
        val runName = runObj.optString("name").trim().ifEmpty { "Workflow" }
        val runNumber = runObj.optInt("run_number")
        val conclusion = runObj.optString("conclusion").let { if (it.isBlank() || it == "null") "-" else it }
        val runUrl = runObj.optString("html_url")
        val lines = mutableListOf<String>()
        lines.add("Run: $runName #$runNumber — $conclusion (branch ${runObj.optString("head_branch")}, ${runObj.optString("event")})")
        lines.add("Run ID: $runId · ${shortDate(runObj.optString("created_at"))}")
        if (runUrl.isNotEmpty()) lines.add("URL: $runUrl")

        val failedNames = mutableListOf<String>()
        val outJobs = JSONArray()
        val jobsResp = get(ctx, "$API/repos/${repo.owner}/${repo.name}/actions/runs/$runId/jobs?per_page=50")
        if (jobsResp.code == 200) {
            val jobs = JSONObject(jobsResp.body).optJSONArray("jobs") ?: JSONArray()
            val failedJobs = mutableListOf<JSONObject>()
            for (i in 0 until jobs.length()) {
                val j = jobs.optJSONObject(i) ?: continue
                val c = j.optString("conclusion")
                if (c.isNotEmpty() && c != "success" && c != "skipped" && c != "neutral") failedJobs.add(j)
            }
            if (failedJobs.isEmpty()) {
                lines.add("Jobs list me koi failed job nahi mila (run abhi chal raha ho to baad me try karo).")
            } else {
                lines.add("Failed jobs (${failedJobs.size}):")
            }
            for (j in failedJobs) {
                val jobName = j.optString("name").trim().ifEmpty { "job" }
                failedNames.add(jobName)
                val jobId = j.optLong("id")
                val jobConclusion = j.optString("conclusion")
                val failedSteps = mutableListOf<String>()
                val stepsOut = JSONArray()
                j.optJSONArray("steps")?.let { steps ->
                    for (k in 0 until steps.length()) {
                        val s = steps.optJSONObject(k) ?: continue
                        val sc = s.optString("conclusion")
                        if (sc == "failure" || sc == "timed_out" || sc == "cancelled") {
                            val sn = s.optString("name").trim()
                            if (sn.isNotEmpty()) failedSteps.add(sn)
                            stepsOut.put(JSONObject().put("number", s.optInt("number")).put("name", sn).put("conclusion", sc))
                        }
                    }
                }
                lines.add("- $jobName [$jobConclusion]" + (if (failedSteps.isNotEmpty()) " — failed steps: ${failedSteps.joinToString(", ")}" else ""))
                val jobUrl = j.optString("html_url")
                if (jobUrl.isNotEmpty()) lines.add("  $jobUrl")
                outJobs.put(JSONObject().put("id", jobId).put("name", jobName).put("conclusion", jobConclusion)
                    .put("failed_steps", stepsOut).put("url", jobUrl))
            }
        } else {
            lines.add("Jobs list nahi mili: ${apiError(jobsResp, "Jobs")}")
        }

        val baseExtra: JSONObject.() -> Unit = {
            put("found", true)
            put("run_id", runId)
            put("run_name", runName)
            put("run_number", runNumber)
            put("conclusion", conclusion)
            put("url", runUrl)
            put("jobs", outJobs)
        }

        val tok = token(ctx)
        if (tok.isEmpty()) {
            lines.add("")
            lines.add("Exact error lines nikalne ke liye GitHub token chahiye (logs download auth maangta hai). Set karo: github action=set_token token=ghp_...")
            return ok(lines.joinToString("\n")) {
                baseExtra()
                put("needs_token", true)
                put("errors", JSONArray())
            }
        }

        val logsResp = getRaw(ctx, "$API/repos/${repo.owner}/${repo.name}/actions/runs/$runId/logs")
        if (logsResp.code != 200) {
            lines.add("")
            lines.add("Logs download nahi hue: ${apiError(logsResp, "Logs")}")
            return ok(lines.joinToString("\n")) {
                baseExtra()
                put("needs_token", false)
                put("errors", JSONArray())
            }
        }
        val errors = extractErrors(logsResp.bytes ?: ByteArray(0), failedNames, max = 15)
        lines.add("")
        if (errors.isEmpty()) {
            lines.add("Logs download hue, par common error lines (error:, e:, FAILURE, What went wrong, exit code) nahi mile. Full logs GitHub run page par dekho.")
        } else {
            lines.add("Error lines (${errors.size}):")
            for (e in errors) lines.add("• $e")
        }
        return ok(lines.joinToString("\n")) {
            baseExtra()
            put("needs_token", false)
            put("errors", JSONArray(errors))
        }
    }

    private fun extractErrors(zipBytes: ByteArray, failedJobs: List<String>, max: Int): List<String> {
        val out = LinkedHashSet<String>()
        if (zipBytes.isEmpty()) return emptyList()
        var scanned = 0
        var totalBytes = 0L
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                while (out.size < max && scanned < 60 && totalBytes < 6_000_000L) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.orEmpty()
                    if (!name.endsWith(".txt") && !name.endsWith(".log")) continue
                    scanned++
                    val sb = StringBuilder()
                    val buf = ByteArray(8192)
                    var entryBytes = 0
                    while (true) {
                        val read = zip.read(buf)
                        if (read <= 0) break
                        entryBytes += read
                        totalBytes += read
                        if (entryBytes > 1_500_000) break
                        sb.append(String(buf, 0, read, Charsets.UTF_8))
                    }
                    val text = sb.toString()
                    for (line in GitHubCore.extractErrors(text, max * 2)) {
                        if (out.add(line) && out.size >= max) break
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return out.toList().take(max)
    }

    private fun releaseNotes(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val from = args.optString("from").trim().ifEmpty { args.optString("base").trim() }
        val to = args.optString("to").trim().ifEmpty { args.optString("head").trim() }
        val messages = mutableListOf<String>()
        var compareUrl = ""
        if (from.isNotEmpty() && to.isNotEmpty()) {
            val r = get(ctx, "$API/repos/${repo.owner}/${repo.name}/compare/${Uri.encode(from)}...${Uri.encode(to)}?per_page=100")
            if (r.code != 200) return fail(apiError(r, "Compare"))
            val j = JSONObject(r.body)
            compareUrl = j.optString("html_url")
            val arr = j.optJSONArray("commits") ?: JSONArray()
            for (i in 0 until arr.length()) {
                messages.add(arr.optJSONObject(i)?.optJSONObject("commit")?.optString("message").orEmpty())
            }
        } else {
            val limit = args.optInt("limit", 30).coerceIn(1, 100)
            val ref = args.optString("branch").trim().ifEmpty { args.optString("ref").trim() }
            val url = "$API/repos/${repo.owner}/${repo.name}/commits?per_page=$limit" +
                if (ref.isNotEmpty()) "&sha=${Uri.encode(ref)}" else ""
            val r = get(ctx, url)
            if (r.code != 200) return fail(apiError(r, "Commits"))
            val arr = JSONArray(r.body)
            for (i in 0 until arr.length()) {
                messages.add(arr.optJSONObject(i)?.optJSONObject("commit")?.optString("message").orEmpty())
            }
        }
        val notes = GitHubCore.releaseNotes(messages)
        if (notes.isEmpty()) {
            return ok("${repo.slug}: release notes ke liye koi meaningful commit nahi mila (${messages.size} commits check kiye).") {
                put("count", messages.size)
                put("notes", "")
            }
        }
        val header = "Release notes for ${repo.slug} (${messages.size} commits" +
            (if (compareUrl.isNotEmpty()) " · $compareUrl" else "") + "):"
        return ok("$header\n\n$notes") {
            put("count", messages.size)
            put("notes", notes)
            if (compareUrl.isNotEmpty()) put("url", compareUrl)
        }
    }

    private fun countFromLink(resp: Resp): Int? {
        if (resp.code != 200) return null
        val m = Regex("[?&]page=(\\d+)>[^,]*;\\s*rel=\"last\"").find(resp.link)
        if (m != null) return m.groupValues[1].toIntOrNull()
        return try {
            JSONArray(resp.body).length()
        } catch (_: Throwable) {
            null
        }
    }

    private fun digest(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val repoResp = get(ctx, "$API/repos/${repo.owner}/${repo.name}")
        if (repoResp.code != 200) return fail(apiError(repoResp, "Digest"))
        val rj = JSONObject(repoResp.body)
        val lines = mutableListOf<String>()
        lines.add("GitHub digest: ${rj.optString("full_name").ifEmpty { repo.slug }}")
        val desc = rj.optString("description").trim()
        if (desc.isNotEmpty()) lines.add(desc)
        lines.add(
            "Visibility: ${if (rj.optBoolean("private")) "private" else "public"} · Branch: ${rj.optString("default_branch").ifEmpty { "-" }} · " +
                "Language: ${rj.optString("language").trim().ifEmpty { "-" }}"
        )
        lines.add("Stars: ${rj.optInt("stargazers_count")} · Forks: ${rj.optInt("forks_count")} · Open issues+PRs: ${rj.optInt("open_issues_count")}")

        val cResp = get(ctx, "$API/repos/${repo.owner}/${repo.name}/commits?per_page=3")
        if (cResp.code == 200) {
            val arr = JSONArray(cResp.body)
            if (arr.length() > 0) {
                lines.add("Latest commits:")
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val commit = o.optJSONObject("commit")
                    val msg = firstLine(commit?.optString("message").orEmpty())
                    val author = o.optJSONObject("author")?.optString("login").orEmpty()
                        .ifEmpty { commit?.optJSONObject("author")?.optString("name").orEmpty() }
                    lines.add("- ${o.optString("sha").take(7)} $msg" + (if (author.isNotEmpty()) " — $author" else ""))
                }
            }
        } else {
            lines.add("Latest commits: fetch nahi hue (HTTP ${cResp.code}).")
        }

        val prResp = get(ctx, "$API/repos/${repo.owner}/${repo.name}/pulls?state=open&per_page=1")
        val openPrs = countFromLink(prResp)
        if (openPrs != null) lines.add("Open pull requests: $openPrs")

        val runResp = get(ctx, "$API/repos/${repo.owner}/${repo.name}/actions/runs?per_page=1")
        if (runResp.code == 200) {
            val run = JSONObject(runResp.body).optJSONArray("workflow_runs")?.optJSONObject(0)
            if (run != null) {
                val conclusion = run.optString("conclusion").let { if (it.isBlank() || it == "null") run.optString("status") else it }
                lines.add(
                    "Latest workflow: ${run.optString("name").ifEmpty { "Workflow" }} #${run.optInt("run_number")} — $conclusion " +
                        "(${shortDate(run.optString("created_at"))})"
                )
            } else {
                lines.add("Latest workflow: koi run nahi.")
            }
        }

        val url = rj.optString("html_url")
        if (url.isNotEmpty()) lines.add("URL: $url")
        return ok(lines.joinToString("\n")) {
            put("repo", rj.optString("full_name").ifEmpty { repo.slug })
            put("stars", rj.optInt("stargazers_count"))
            put("forks", rj.optInt("forks_count"))
            put("open_issues", rj.optInt("open_issues_count"))
            if (openPrs != null) put("open_prs", openPrs)
            if (url.isNotEmpty()) put("url", url)
        }
    }

    private fun setToken(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("token").trim().ifEmpty { args.optString("value").trim() }
        if (raw.isEmpty()) {
            return fail("Token do: github action=set_token token=ghp_... ya fine-grained github_pat_... (read-only token kaafi hai).")
        }
        if (raw.length < 20 || raw.any { it.isWhitespace() }) {
            return fail("Token valid nahi lag raha (bahut chhota ya space hai). GitHub PAT paste karo.")
        }
        var login = ""
        var verifyNote = ""
        try {
            val request = baseRequest("$API/user", raw, "application/vnd.github+json").build()
            client.newCall(request).execute().use { resp ->
                when (resp.code) {
                    200 -> login = try {
                        JSONObject(resp.body?.string().orEmpty()).optString("login").trim()
                    } catch (_: Throwable) {
                        ""
                    }
                    401 -> return fail("GitHub token invalid hai (401). Naya classic/fine-grained PAT banao aur dobara set karo.")
                    else -> verifyNote = "HTTP ${resp.code}"
                }
            }
        } catch (t: Throwable) {
            verifyNote = t.message ?: t.javaClass.simpleName
        }
        if (!SecureStore.put(ctx, TOKEN_NAME, raw)) {
            return fail("Token encrypt karke save nahi hua (Keystore issue); dobara try karo.")
        }
        val sb = StringBuilder("GitHub token securely save ho gaya (AES-256-GCM, SecureStore).")
        if (login.isNotEmpty()) sb.append(" Login verified: @$login.")
        else if (verifyNote.isNotEmpty()) sb.append(" Verification abhi nahi ho payi ($verifyNote), lekin token save hai.")
        sb.append(" Ab 5000 requests/hour milengi; private repos bhi access honge.")
        return ok(sb.toString()) {
            put("configured", true)
            if (login.isNotEmpty()) put("login", login)
        }
    }

    private fun clearToken(ctx: Context): JSONObject {
        val had = secureTokenPresent(ctx)
        SecureStore.remove(ctx, TOKEN_NAME)
        return ok(
            if (had) "GitHub token delete ho gaya. Ab sirf public repos access honge (60 req/hour)."
            else "Pehle se koi GitHub token saved nahi tha."
        ) {
            put("configured", false)
        }
    }

    private fun apiPath(path: String): String =
        path.split('/').filter { it.isNotEmpty() }.joinToString("/") { Uri.encode(it) }

    private fun getRawText(ctx: Context, url: String, accept: String): String {
        return try {
            val req = baseRequest(url, token(ctx), accept).build()
            client.newCall(req).execute().use { r ->
                if (r.isSuccessful) r.body?.string().orEmpty() else ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun codeSearch(ctx: Context, args: JSONObject): JSONObject {
        val term = args.optString("query").trim().ifEmpty { args.optString("q").trim() }
            .ifEmpty { args.optString("keyword").trim() }.ifEmpty { args.optString("text").trim() }
        val filename = args.optString("filename").trim().ifEmpty { args.optString("file").trim() }
        if (term.isEmpty() && filename.isEmpty()) {
            return fail("Kya search karna hai batao: query=... (optional: repo=owner/name, language=kotlin, filename=Main.kt, path=app/src, user=owner).")
        }
        val repoRaw = args.optString("repo").trim()
        val repo = if (repoRaw.isEmpty()) null else (GitHubCore.parseRepo(repoRaw) ?: return fail(repoHelp()))
        val tok = token(ctx)
        if (tok.isEmpty()) {
            return fail("Code search ke liye GitHub token chahiye (GitHub code search API authenticated hai). Pehle set karo: github action=set_token token=ghp_... (read-only ya fine-grained token kaafi hai).")
        }
        val q = GitHubCore.buildCodeSearchQuery(
            term = term,
            repo = repo,
            user = args.optString("user").trim().ifEmpty { args.optString("owner").trim() }.let { if (repo == null) it else "" },
            language = args.optString("language").trim().ifEmpty { args.optString("lang").trim() },
            filename = filename,
            path = args.optString("path").trim().ifEmpty { args.optString("dir").trim() }
        )
        if (q.isBlank()) return fail("Search query khali hai.")
        val limit = args.optInt("limit", 10).coerceIn(1, 30)
        val url = "$API/search/code?q=${Uri.encode(q)}&per_page=$limit"
        val r = get(ctx, url)
        if (r.code != 200) {
            val extra = apiError(r, "Code search")
            val hint = if (r.code == 401 || (r.code == 403 && !r.body.contains("rate limit", ignoreCase = true))) {
                "\nTip: classic token me 'repo' scope ya fine-grained token me 'Code search' read permission chahiye."
            } else ""
            return fail(extra + hint)
        }
        val j = JSONObject(r.body)
        val total = j.optInt("total_count", 0)
        val items = j.optJSONArray("items") ?: JSONArray()
        val arr = JSONArray()
        val lines = mutableListOf<String>()
        val incomplete = j.optBoolean("incomplete_results", false)
        if (total == 0 || items.length() == 0) {
            return ok("Code search: '$q' — koi match nahi mila.\nQuery simple rakho (jaise filename=Main.kt, language=kotlin, repo=owner/name) ya spelling check karo.") {
                put("total", 0)
                put("results", JSONArray())
                put("query", q)
            }
        }
        lines.add("Code search: '$q' — $total match(es) (showing ${minOf(items.length(), limit)})" + (if (incomplete) " [incomplete results]" else "") + ":")
        val maxItems = minOf(items.length(), limit)
        for (i in 0 until maxItems) {
            val o = items.optJSONObject(i) ?: continue
            val repoName = o.optJSONObject("repository")?.optString("full_name").orEmpty()
            val path = o.optString("path")
            val name = o.optString("name").ifEmpty { path.substringAfterLast('/') }
            val html = o.optString("html_url")
            lines.add("${arr.length() + 1}. $repoName — $path")
            if (html.isNotEmpty()) lines.add("   $html")
            arr.put(JSONObject().put("repo", repoName).put("path", path).put("name", name).put("url", html))
        }
        return ok(lines.joinToString("\n")) {
            put("total", total)
            put("shown", arr.length())
            put("results", arr)
            put("query", q)
            put("incomplete_results", incomplete)
        }
    }

    private fun repoSummary(ctx: Context, args: JSONObject): JSONObject {
        val repo = repoArg(args) ?: return fail(repoHelp())
        val metaResp = get(ctx, "$API/repos/${repo.owner}/${repo.name}")
        if (metaResp.code != 200) return fail(apiError(metaResp, "Repo summary"))
        val meta = JSONObject(metaResp.body)
        val defaultBranch = meta.optString("default_branch").ifEmpty { "main" }
        val branch = args.optString("branch").trim().ifEmpty { defaultBranch }
        val readmeChars = args.optInt("readme_chars", 1000).coerceIn(0, 3000)

        val treeResp = get(ctx, "$API/repos/${repo.owner}/${repo.name}/git/trees/${Uri.encode(branch)}?recursive=1")
        var truncated = false
        val paths = mutableListOf<String>()
        if (treeResp.code == 200) {
            val t = JSONObject(treeResp.body)
            truncated = t.optBoolean("truncated", false)
            val arr = t.optJSONArray("tree") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("type") == "blob") paths.add(o.optString("path"))
            }
        }
        val stats = GitHubCore.summarizeTree(paths)
        val tree = JSONObject()
            .put("branch", branch)
            .put("files", stats.totalFiles)
            .put("truncated", truncated)

        val langResp = get(ctx, "$API/repos/${repo.owner}/${repo.name}/languages")
        val langMap = LinkedHashMap<String, Long>()
        if (langResp.code == 200) {
            try {
                val o = JSONObject(langResp.body)
                for (k in o.keys()) {
                    val v = o.optLong(k, 0L)
                    if (v > 0) langMap[k] = v
                }
            } catch (_: Throwable) {
            }
        }
        val shares = GitHubCore.languageShares(langMap, 5)

        val readmePath = if (readmeChars > 0) GitHubCore.pickReadme(paths) else null
        val readmeRaw = if (readmePath != null) {
            getRawText(
                ctx,
                "$API/repos/${repo.owner}/${repo.name}/contents/${apiPath(readmePath)}?ref=${Uri.encode(branch)}",
                "application/vnd.github.raw"
            )
        } else ""
        val excerpt = if (readmeChars > 0) GitHubCore.readmeExcerpt(readmeRaw, readmeChars) else ""

        val lines = mutableListOf<String>()
        val fullName = meta.optString("full_name").ifEmpty { repo.slug }
        lines.add("$fullName — ${if (meta.optBoolean("private")) "private" else "public"} repo summary")
        val desc = meta.optString("description").trim()
        if (desc.isNotEmpty()) lines.add("Description: $desc")
        val topics = mutableListOf<String>()
        meta.optJSONArray("topics")?.let { ta ->
            for (i in 0 until ta.length()) ta.optString(i).takeIf { it.isNotBlank() }?.let { topics.add(it) }
        }
        if (topics.isNotEmpty()) lines.add("Topics: ${topics.joinToString(", ")}")
        val sizeKb = meta.optLong("size")
        val sizeText = if (sizeKb >= 1024) String.format(Locale.US, "%.1f MB", sizeKb / 1024.0) else "$sizeKb KB"
        lines.add(
            "Stars: ${meta.optInt("stargazers_count")} · Forks: ${meta.optInt("forks_count")} · " +
                "Watchers: ${meta.optInt("subscribers_count")} · Open issues: ${meta.optInt("open_issues_count")} · Size: $sizeText"
        )
        val license = meta.optJSONObject("license")?.let {
            it.optString("spdx_id").ifEmpty { it.optString("name") }
        }.orEmpty()
        val metaBits = mutableListOf<String>()
        meta.optString("language").trim().takeIf { it.isNotEmpty() }?.let { metaBits.add("Main language: $it") }
        license.takeIf { it.isNotEmpty() && it != "NOASSERTION" }?.let { metaBits.add("License: $it") }
        metaBits.add("Default branch: $defaultBranch")
        if (branch != defaultBranch) metaBits.add("Summary branch: $branch")
        lines.add(metaBits.joinToString(" · "))
        lines.add("Pushed: ${shortDate(meta.optString("pushed_at")).ifEmpty { "-" }} · Updated: ${shortDate(meta.optString("updated_at")).ifEmpty { "-" }}")
        lines.add("URL: ${meta.optString("html_url")}")
        if (treeResp.code == 200) {
            lines.add("Files: ${stats.totalFiles}" + (if (truncated) " (GitHub tree truncated — ye approx count hai)" else ""))
            if (stats.topDirs.isNotEmpty()) {
                lines.add("Top folders: " + stats.topDirs.joinToString(" · ") { "${it.first}/ (${it.second})" })
            }
            if (stats.extensions.isNotEmpty()) {
                lines.add("File types: " + stats.extensions.joinToString(" · ") { "${it.first} (${it.second})" })
            }
            if (stats.rootFiles.isNotEmpty()) lines.add("Root files: " + stats.rootFiles.joinToString(", "))
        } else {
            lines.add("Tree: ${apiError(treeResp, "Tree")}")
        }
        if (shares.isNotEmpty()) {
            lines.add(
                "Languages: " + shares.joinToString(" · ") {
                    "${it.name} ${String.format(Locale.US, "%.1f", it.percent)}%"
                }
            )
        }
        if (readmePath != null) {
            lines.add("README ($readmePath):")
            lines.add(excerpt.ifEmpty { "(README khali hai ya fetch nahi hua)" })
        } else if (readmeChars == 0) {
            lines.add("README: skipped (readme_chars=0)")
        } else if (treeResp.code == 200) {
            lines.add("README: nahi mila")
        }
        return ok(lines.joinToString("\n")) {
            put("repo", fullName)
            put("description", desc)
            put("stars", meta.optInt("stargazers_count"))
            put("forks", meta.optInt("forks_count"))
            put("open_issues", meta.optInt("open_issues_count"))
            put("url", meta.optString("html_url"))
            put("tree", tree)
            val langs = JSONArray()
            shares.forEach { langs.put(JSONObject().put("name", it.name).put("percent", it.percent).put("bytes", it.bytes)) }
            put("languages", langs)
            if (readmePath != null) put("readme", readmePath) else put("readme", "")
            put("top_folders", JSONArray().also { a -> stats.topDirs.forEach { a.put(JSONObject().put("name", it.first).put("files", it.second)) } })
        }
    }

    private fun secureTokenPresent(ctx: Context): Boolean =
        SecureStore.has(ctx, TOKEN_NAME) || token(ctx).isNotEmpty()

    private fun status(ctx: Context): JSONObject {
        val tok = token(ctx)
        val lines = mutableListOf<String>()
        lines.add(
            "GitHub integration: " + if (tok.isNotEmpty()) "token configured (encrypted, SecureStore)"
            else "no token — sirf public repos, 60 requests/hour"
        )
        var remaining = -1
        var limit = -1
        var reset = 0L
        try {
            val r = get(ctx, "$API/rate_limit")
            if (r.code == 200) {
                val core = JSONObject(r.body).optJSONObject("resources")?.optJSONObject("core")
                if (core != null) {
                    limit = core.optInt("limit", -1)
                    remaining = core.optInt("remaining", -1)
                    reset = core.optLong("reset", 0L) * 1000L
                }
            } else if (r.code == 401) {
                lines.add("Saved token invalid lag raha hai (401); github action=set_token se naya token set karo.")
            }
        } catch (_: Throwable) {
        }
        if (limit > 0) {
            lines.add("Rate limit: $remaining / $limit remaining" + (if (reset > 0) " · resets ${shortDate(java.time.Instant.ofEpochMilli(reset).toString())} UTC" else ""))
        }
        if (tok.isEmpty()) lines.add("Token set karne ke liye: github action=set_token token=ghp_...")
        return ok(lines.joinToString("\n")) {
            put("configured", tok.isNotEmpty())
            if (limit > 0) {
                put("limit", limit)
                put("remaining", remaining)
                put("reset", reset)
            }
        }
    }
}
