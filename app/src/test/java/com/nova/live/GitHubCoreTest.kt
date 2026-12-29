package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubCoreTest {

    @Test
    fun parseRepoHandlesAllUrlForms() {
        val expected = GitHubCore.RepoRef("manavharpal309", "Nova-ai")
        assertEquals(expected, GitHubCore.parseRepo("manavharpal309/Nova-ai"))
        assertEquals(expected, GitHubCore.parseRepo("https://github.com/manavharpal309/Nova-ai"))
        assertEquals(expected, GitHubCore.parseRepo("http://www.github.com/manavharpal309/Nova-ai.git"))
        assertEquals(expected, GitHubCore.parseRepo("https://github.com/manavharpal309/Nova-ai/issues/12"))
        assertEquals(expected, GitHubCore.parseRepo("https://github.com/manavharpal309/Nova-ai?tab=readme"))
        assertEquals(expected, GitHubCore.parseRepo("git@github.com:manavharpal309/Nova-ai.git"))
        assertEquals(expected, GitHubCore.parseRepo("github.com/manavharpal309/Nova-ai/"))
        assertEquals(expected, GitHubCore.parseRepo("  manavharpal309/Nova-ai  "))
        assertEquals("manavharpal309/Nova-ai", expected.slug)
    }

    @Test
    fun parseRepoRejectsInvalidInput() {
        assertNull(GitHubCore.parseRepo(""))
        assertNull(GitHubCore.parseRepo("   "))
        assertNull(GitHubCore.parseRepo("justone"))
        assertNull(GitHubCore.parseRepo("github.com/onlyowner"))
        assertNull(GitHubCore.parseRepo("bad owner/repo"))
        assertNull(GitHubCore.parseRepo("owner/rep\$o"))
        assertNull(GitHubCore.parseRepo(".hidden/repo"))
        assertNull(GitHubCore.parseRepo("owner/.git"))
        assertNull(GitHubCore.parseRepo("owner.name/" + "r".repeat(101)))
        assertEquals("my.repo", GitHubCore.parseRepo("org/my.repo.git")?.name)
    }

    @Test
    fun stripAnsiRemovesColorCodes() {
        assertEquals("e: foo", GitHubCore.stripAnsi("\u001B[31me: foo\u001B[0m"))
        assertEquals("plain", GitHubCore.stripAnsi("plain"))
        assertEquals("a b", GitHubCore.stripAnsi("\u001B[1;32ma\u001B[0m \u001B[31mb\u001B[0m"))
    }

    @Test
    fun extractErrorsPullsBuildFailuresAndDedupes() {
        val log = listOf(
            "> Task :app:compileDebugKotlin FAILED",
            "e: file:///x/Foo.kt:10:5 Unresolved reference: bar",
            "\u001B[31merror:\u001B[0m something broke",
            "e: file:///x/Foo.kt:10:5 Unresolved reference: bar",
            "FAILURE: Build failed with an exception.",
            "* What went wrong:",
            "Execution failed for task ':app:compileDebugKotlin'.",
            "> Process completed with exit code 1.",
            "##[error]Process completed with exit code 1.",
            "Some normal line",
            "warning: ignored warning"
        ).joinToString("\n")

        val errors = GitHubCore.extractErrors(log)
        assertTrue(errors.contains("e: file:///x/Foo.kt:10:5 Unresolved reference: bar"))
        assertTrue(errors.contains("error: something broke"))
        assertTrue(errors.contains("FAILURE: Build failed with an exception."))
        assertTrue(errors.contains("* What went wrong:"))
        assertTrue(errors.contains("Execution failed for task ':app:compileDebugKotlin'."))
        assertTrue(errors.contains("> Process completed with exit code 1."))
        assertTrue(errors.contains("##[error]Process completed with exit code 1."))
        assertFalse(errors.any { it == "Some normal line" })
        assertFalse(errors.any { it.contains("warning") })
        assertEquals(1, errors.count { it.contains("Unresolved reference") })
        assertEquals(7, errors.size)

        val limited = GitHubCore.extractErrors(log, max = 2)
        assertEquals(2, limited.size)
        assertEquals(errors.take(2), limited)

        val long = listOf("e: " + "x".repeat(500), "What went wrong").joinToString("\n")
        assertEquals(listOf("What went wrong"), GitHubCore.extractErrors(long))
        assertTrue(GitHubCore.extractErrors("all good\nno issues here").isEmpty())
    }

    @Test
    fun releaseNotesGroupsCommits() {
        val notes = GitHubCore.releaseNotes(
            listOf(
                "feat: add travel planner",
                "Add study flashcards",
                "feat: add travel planner",
                "fix: crash on empty deck",
                "Fixed UPI parser edge case",
                "chore: bump version",
                "refactor tools",
                "random update",
                "Merge pull request #5 from foo/bar",
                "Merge branch 'main'",
                ""
            )
        )
        assertTrue(notes.contains("Features:\n- feat: add travel planner\n- Add study flashcards"))
        assertTrue(notes.contains("Fixes:\n- fix: crash on empty deck\n- Fixed UPI parser edge case"))
        assertTrue(notes.contains("Other:\n- chore: bump version\n- refactor tools\n- random update"))
        assertFalse(notes.contains("Merge"))
        assertEquals(1, Regex("- feat: add travel planner").findAll(notes).count())
        assertTrue(notes.indexOf("Features:") < notes.indexOf("Fixes:"))
        assertTrue(notes.indexOf("Fixes:") < notes.indexOf("Other:"))
    }

    @Test
    fun releaseNotesHandlesEmptyAndLimits() {
        assertEquals("", GitHubCore.releaseNotes(emptyList()))
        assertEquals("", GitHubCore.releaseNotes(listOf("", "   ", "Merge pull request #1 from a/b")))

        val onlyFixes = GitHubCore.releaseNotes(listOf("hotfix: broken login", "resolve: memory leak"))
        assertTrue(onlyFixes.startsWith("Fixes:"))
        assertFalse(onlyFixes.contains("Features:"))
        assertFalse(onlyFixes.contains("Other:"))

        val limited = GitHubCore.releaseNotes(
            listOf("feat: one", "feat: two", "feat: three", "fix: four", "fix: five"),
            maxPerSection = 1
        )
        assertTrue(limited.contains("- feat: one"))
        assertFalse(limited.contains("feat: two"))
        assertTrue(limited.contains("- fix: four"))
        assertFalse(limited.contains("fix: five"))

        val multiline = GitHubCore.releaseNotes(listOf("feat: first line\nsecond line body"))
        assertTrue(multiline.contains("- feat: first line"))
        assertFalse(multiline.contains("second line body"))
    }

    @Test
    fun buildCodeSearchQueryBuildsQualifiers() {
        val repo = GitHubCore.RepoRef("manavharpal309", "Nova-ai")
        assertEquals("fun main repo:manavharpal309/Nova-ai language:kotlin filename:Main.kt path:app/src", GitHubCore.buildCodeSearchQuery("fun main", repo, "ignored", "kotlin", "Main.kt", "app/src"))
        assertEquals("socket user:octocat", GitHubCore.buildCodeSearchQuery("socket", null, "octocat"))
        assertEquals("filename:build.gradle", GitHubCore.buildCodeSearchQuery("", null, "", "", "build.gradle", ""))
        assertEquals("", GitHubCore.buildCodeSearchQuery("   "))
    }

    @Test
    fun languageSharesSortsAndComputesPercent() {
        val shares = GitHubCore.languageShares(mapOf("Kotlin" to 7500L, "Java" to 2000L, "XML" to 500L, "Zero" to 0L))
        assertEquals(3, shares.size)
        assertEquals("Kotlin", shares[0].name)
        assertEquals(75.0, shares[0].percent, 1e-6)
        assertEquals("Java", shares[1].name)
        assertEquals(20.0, shares[1].percent, 1e-6)
        assertEquals("XML", shares[2].name)
        assertEquals(5.0, shares[2].percent, 1e-6)
        assertEquals(7500L, shares[0].bytes)
        val limited = GitHubCore.languageShares(mapOf("A" to 10L, "B" to 20L, "C" to 30L), max = 2)
        assertEquals(listOf("C", "B"), limited.map { it.name })
        assertTrue(GitHubCore.languageShares(emptyMap()).isEmpty())
        assertTrue(GitHubCore.languageShares(mapOf("A" to 0L)).isEmpty())
        val tie = GitHubCore.languageShares(mapOf("B" to 10L, "A" to 10L))
        assertEquals(listOf("A", "B"), tie.map { it.name })
    }

    @Test
    fun summarizeTreeCountsFoldersExtensionsAndRoots() {
        val stats = GitHubCore.summarizeTree(
            listOf(
                "README.md",
                "app/build.gradle",
                "app/src/Main.kt",
                "app/src/Main.kt.bak",
                ".github/workflows/build.yml",
                "/docs/guide.md",
                "docs/README.md",
                "LICENSE",
                "",
                "   "
            )
        )
        assertEquals(8, stats.totalFiles)
        assertEquals(listOf("app" to 3, "docs" to 2, ".github" to 1), stats.topDirs)
        assertEquals(listOf("LICENSE", "README.md"), stats.rootFiles)
        val ext = stats.extensions.toMap()
        assertEquals(1, ext[".kt"])
        assertEquals(3, ext[".md"])
        assertEquals(1, ext[".yml"])
        assertEquals(1, ext[".gradle"])
        assertEquals(1, ext[".bak"])
        val limited = GitHubCore.summarizeTree(listOf("a/1.kt", "b/2.kt", "c/3.kt"), maxTop = 1, maxExt = 1)
        assertEquals(1, limited.topDirs.size)
        assertEquals(1, limited.extensions.size)
        assertTrue(GitHubCore.summarizeTree(emptyList()).topDirs.isEmpty())
        assertEquals(0, GitHubCore.summarizeTree(emptyList()).totalFiles)
    }

    @Test
    fun pickReadmePrefersRootAndShortNames() {
        assertEquals("README.md", GitHubCore.pickReadme(listOf("docs/README.md", "app/README.txt", "README.md")))
        assertEquals("readme.rst", GitHubCore.pickReadme(listOf("docs/README.md", "readme.rst")))
        assertEquals("README", GitHubCore.pickReadme(listOf("src/README", "README")))
        assertNull(GitHubCore.pickReadme(listOf("src/Main.kt", "build.gradle")))
        assertNull(GitHubCore.pickReadme(emptyList()))
    }

    @Test
    fun readmeExcerptCleansCommentsAndTruncates() {
        val raw = "# Nova\r\n\r\n<!-- hidden comment -->\r\nKuch text   \r\n\r\n\r\n\r\nAur text"
        val ex = GitHubCore.readmeExcerpt(raw, 500)
        assertEquals("# Nova\n\nKuch text\n\nAur text", ex)
        assertFalse(ex.contains("hidden"))
        val long = "x".repeat(300)
        val cut = GitHubCore.readmeExcerpt(long, 100)
        assertTrue(cut.endsWith("... (aur padhne ke liye repo URL par README dekho)"))
        assertTrue(cut.length < 300)
        assertEquals("", GitHubCore.readmeExcerpt("   \n  \n", 500))
        assertEquals("", GitHubCore.readmeExcerpt(null))
    }
}
