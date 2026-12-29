package com.nova.live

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
}
