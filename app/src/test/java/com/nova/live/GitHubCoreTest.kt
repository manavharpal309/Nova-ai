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
}
