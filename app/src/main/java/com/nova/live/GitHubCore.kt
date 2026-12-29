package com.nova.live

import java.util.Locale

object GitHubCore {

    data class RepoRef(val owner: String, val name: String) {
        val slug: String get() = "$owner/$name"
    }

    private val NAME_RE = Regex("^[A-Za-z0-9_.-]+$")

    fun parseRepo(raw: String): RepoRef? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        text = text.replace(Regex("^git@github\\.com:"), "")
        text = text.replace(Regex("^https?://"), "")
        text = text.replace(Regex("^www\\."), "")
        if (text.startsWith("github.com/")) text = text.removePrefix("github.com/")
        text = text.substringBefore('?').substringBefore('#')
        val parts = text.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val owner = parts[0].trimEnd('.')
        var name = parts[1].trimEnd('.')
        if (name.endsWith(".git")) name = name.removeSuffix(".git")
        if (owner.isEmpty() || name.isEmpty()) return null
        if (owner.length > 39 || name.length > 100) return null
        if (!NAME_RE.matches(owner) || !NAME_RE.matches(name)) return null
        if (owner.startsWith(".") || name.startsWith(".")) return null
        return RepoRef(owner, name)
    }

    fun stripAnsi(line: String): String =
        line.replace(Regex("\u001B\\[[0-9;]*[A-Za-z]"), "")

    private val ERROR_PATTERNS = listOf(
        Regex("^e:\\s"),
        Regex("(?i)\\berror:"),
        Regex("(?i)FAILURE:"),
        Regex("(?i)What went wrong"),
        Regex("(?i)Execution failed"),
        Regex("(?i)Unresolved reference"),
        Regex("(?i)Process completed with exit code"),
        Regex("##\\[error\\]"),
        Regex("(?i)Build failed"),
        Regex("(?i)Could not resolve")
    )

    fun extractErrors(log: String, max: Int = 12): List<String> {
        val limit = max.coerceIn(1, 30)
        val out = LinkedHashSet<String>()
        for (rawLine in log.lineSequence()) {
            val line = stripAnsi(rawLine).trim()
            if (line.isEmpty()) continue
            if (line.length > 400) continue
            if (ERROR_PATTERNS.any { it.containsMatchIn(line) }) {
                out.add(line.take(300))
                if (out.size >= limit) break
            }
        }
        return out.toList()
    }

    private val FEATURE_RE = Regex("(?i)^(feat|feature|add|added|implement|introduce|new)\\b")
    private val FIX_RE = Regex("(?i)^(fix|fixed|bug|bugfix|hotfix|resolve|resolved|patch)\\b")
    private val OTHER_RE = Regex("(?i)^(perf|refactor|chore|bump|update|upgrade|remove|clean|docs?)\\b")

    fun releaseNotes(commits: List<String>, maxPerSection: Int = 15): String {
        val features = LinkedHashSet<String>()
        val fixes = LinkedHashSet<String>()
        val other = LinkedHashSet<String>()
        for (raw in commits) {
            val line = raw.lineSequence().firstOrNull()?.trim().orEmpty()
            if (line.isEmpty()) continue
            if (line.startsWith("Merge pull request") || line.startsWith("Merge branch")) continue
            val title = line.take(200)
            when {
                FIX_RE.containsMatchIn(title) -> fixes.add(title)
                FEATURE_RE.containsMatchIn(title) -> features.add(title)
                OTHER_RE.containsMatchIn(title) -> other.add(title)
                else -> other.add(title)
            }
            if (features.size >= maxPerSection && fixes.size >= maxPerSection && other.size >= maxPerSection) break
        }
        val sections = mutableListOf<String>()
        if (features.isNotEmpty()) {
            sections.add("Features:\n" + features.take(maxPerSection).joinToString("\n") { "- $it" })
        }
        if (fixes.isNotEmpty()) {
            sections.add("Fixes:\n" + fixes.take(maxPerSection).joinToString("\n") { "- $it" })
        }
        if (other.isNotEmpty()) {
            sections.add("Other:\n" + other.take(maxPerSection).joinToString("\n") { "- $it" })
        }
        return sections.joinToString("\n\n")
    }

    data class LangShare(val name: String, val bytes: Long, val percent: Double)

    data class TreeStats(
        val totalFiles: Int,
        val topDirs: List<Pair<String, Int>>,
        val rootFiles: List<String>,
        val extensions: List<Pair<String, Int>>
    )

    fun buildCodeSearchQuery(
        term: String,
        repo: RepoRef? = null,
        user: String = "",
        language: String = "",
        filename: String = "",
        path: String = ""
    ): String {
        val parts = mutableListOf(term.trim())
        if (repo != null) parts.add("repo:${repo.slug}")
        else if (user.isNotBlank()) parts.add("user:${user.trim()}")
        if (language.isNotBlank()) parts.add("language:${language.trim()}")
        if (filename.isNotBlank()) parts.add("filename:${filename.trim()}")
        if (path.isNotBlank()) parts.add("path:${path.trim()}")
        return parts.filter { it.isNotEmpty() }.joinToString(" ")
    }

    fun languageShares(languages: Map<String, Long>, max: Int = 5): List<LangShare> {
        val total = languages.values.filter { it > 0 }.sum()
        if (total <= 0) return emptyList()
        return languages.entries
            .filter { it.value > 0 }
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .take(max.coerceAtLeast(1))
            .map { LangShare(it.key, it.value, it.value * 100.0 / total) }
    }

    fun summarizeTree(paths: List<String>, maxTop: Int = 12, maxExt: Int = 8): TreeStats {
        val dirs = HashMap<String, Int>()
        val exts = HashMap<String, Int>()
        val roots = mutableListOf<String>()
        var total = 0
        for (raw in paths) {
            val p = raw.trim().trimStart('/')
            if (p.isEmpty()) continue
            total++
            val slash = p.indexOf('/')
            if (slash > 0) {
                val top = p.substring(0, slash)
                dirs[top] = (dirs[top] ?: 0) + 1
            } else if (slash < 0) {
                roots.add(p)
            }
            val name = p.substringAfterLast('/')
            val dot = name.lastIndexOf('.')
            if (dot > 0 && dot < name.length - 1) {
                val ext = "." + name.substring(dot + 1).lowercase(Locale.ROOT).take(12)
                exts[ext] = (exts[ext] ?: 0) + 1
            }
        }
        val topDirs = dirs.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase(Locale.ROOT) })
            .take(maxTop.coerceAtLeast(1))
            .map { it.key to it.value }
        val topExt = exts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(maxExt.coerceAtLeast(1))
            .map { it.key to it.value }
        return TreeStats(total, topDirs, roots.sortedBy { it.lowercase(Locale.ROOT) }.take(15), topExt)
    }

    fun pickReadme(paths: List<String>): String? {
        val candidates = paths.filter { p ->
            val name = p.substringAfterLast('/').lowercase(Locale.ROOT)
            name == "readme" || name.startsWith("readme.") || name.startsWith("readme_") || name.startsWith("readme-")
        }
        if (candidates.isEmpty()) return null
        return candidates.sortedWith(compareBy({ if (it.contains('/')) 1 else 0 }, { it.length })).first()
    }

    fun readmeExcerpt(raw: String?, max: Int = 1200): String {
        var text = (raw ?: "").replace("\r\n", "\n").replace('\r', '\n')
        text = Regex("<!--[\\s\\S]*?-->").replace(text, "")
        val cleaned = mutableListOf<String>()
        var blank = 0
        for (line in text.split('\n')) {
            val ln = line.trimEnd()
            if (ln.isBlank()) {
                blank++
                if (blank <= 1 && cleaned.isNotEmpty()) cleaned.add("")
            } else {
                blank = 0
                cleaned.add(ln)
            }
        }
        val joined = cleaned.joinToString("\n").trim()
        val limit = max.coerceIn(80, 20000)
        return if (joined.length <= limit) joined else joined.take(limit).trimEnd() + "\n... (aur padhne ke liye repo URL par README dekho)"
    }
}
