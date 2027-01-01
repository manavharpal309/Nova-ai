package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeLiveCoreTest {

    @Test
    fun parseSnapshotReadsCountersEventsAndAnswer() {
        val raw = """
            {"exists":true,"steps":3,"tools":5,"errors":1,"tokens":8200,"cost":0.0,
             "session":"ses_123","status":"Code edit kiya: Main.kt","file":"Main.kt",
             "last_error":"Command fail: exit 1","answer":"Sab ho gaya",
             "events":[{"k":"cmd","t":"> ./gradlew test"},{"k":"error","t":"Command fail: exit 1"},{"k":"fixed","t":"Fix ho gaya: Main.kt"},{"k":"code","t":"-old\n+new"}]}
        """.trimIndent()
        val snap = OpenCodeLiveCore.parseSnapshot(raw)
        assertNotNull(snap)
        snap!!
        assertTrue(snap.exists)
        assertEquals(3, snap.steps)
        assertEquals(5, snap.tools)
        assertEquals(1, snap.errors)
        assertEquals(8200L, snap.tokens)
        assertEquals("ses_123", snap.sessionId)
        assertEquals("Code edit kiya: Main.kt", snap.status)
        assertEquals("Main.kt", snap.file)
        assertEquals("Command fail: exit 1", snap.lastError)
        assertEquals("Sab ho gaya", snap.answer)
        assertEquals(4, snap.events.size)
        assertEquals("error", snap.events[1].kind)
        assertEquals("-old\n+new", snap.events[3].text)
    }

    @Test
    fun parseSnapshotHandlesNoiseAndRejectsGarbage() {
        val noisy = "warning line\n{\"exists\":true,\"steps\":1,\"events\":[]}\n"
        val snap = OpenCodeLiveCore.parseSnapshot(noisy)
        assertNotNull(snap)
        assertEquals(1, snap!!.steps)
        assertTrue(snap.events.isEmpty())
        assertNull(OpenCodeLiveCore.parseSnapshot(""))
        assertNull(OpenCodeLiveCore.parseSnapshot("not json at all"))
    }

    @Test
    fun parseSnapshotDefaultsMissingFields() {
        val snap = OpenCodeLiveCore.parseSnapshot("{\"exists\":true}")!!
        assertEquals(0, snap.steps)
        assertEquals(0, snap.tools)
        assertEquals(0, snap.errors)
        assertEquals(0L, snap.tokens)
        assertEquals(0.0, snap.costUsd, 0.0001)
        assertTrue(snap.events.isEmpty())
    }

    @Test
    fun elapsedTextFormatsSecondsMinutesHours() {
        assertEquals("0s", OpenCodeLiveCore.elapsedText(0L))
        assertEquals("5s", OpenCodeLiveCore.elapsedText(5900L))
        assertEquals("1m 05s", OpenCodeLiveCore.elapsedText(65000L))
        assertEquals("1h 02m", OpenCodeLiveCore.elapsedText(3720000L))
        assertEquals("0s", OpenCodeLiveCore.elapsedText(-50L))
    }

    @Test
    fun metaTextBuildsCompactSummary() {
        assertEquals("", OpenCodeLiveCore.metaText(0, 0, 0, 0L, 0.0))
        assertEquals("Step 2 · 3 tools", OpenCodeLiveCore.metaText(2, 3, 0, 0L, 0.0))
        assertEquals(
            "Step 4 · 6 tools · 2 errors · 8.2k tokens",
            OpenCodeLiveCore.metaText(4, 6, 2, 8200L, 0.0)
        )
        assertEquals(
            "1 error · 1.2M tokens · $0.0123",
            OpenCodeLiveCore.metaText(0, 0, 1, 1_200_000L, 0.0123)
        )
        assertEquals("999 tokens", OpenCodeLiveCore.metaText(0, 0, 0, 999L, 0.0))
    }

    @Test
    fun badgeAndToneReflectState() {
        assertEquals("LIVE", OpenCodeLiveCore.badgeLabel(true, null, false))
        assertEquals("DONE", OpenCodeLiveCore.badgeLabel(false, true, false))
        assertEquals("FAILED", OpenCodeLiveCore.badgeLabel(false, false, false))
        assertEquals("STOPPED", OpenCodeLiveCore.badgeLabel(false, false, true))
        assertEquals("IDLE", OpenCodeLiveCore.badgeLabel(false, null, false))

        assertEquals("live", OpenCodeLiveCore.statusTone("Command chal raha hai: ls"))
        assertEquals("error", OpenCodeLiveCore.statusTone("Error aaya — fix kar rahi hai…"))
        assertEquals("error", OpenCodeLiveCore.statusTone("Fail ho gaya — error aaya"))
        assertEquals("done", OpenCodeLiveCore.statusTone("Fix ho gaya ✓"))
        assertEquals("done", OpenCodeLiveCore.statusTone("Kaam ho gaya ✓"))
        assertEquals("warn", OpenCodeLiveCore.statusTone("Stop kar diya gaya"))
    }

    @Test
    fun answerFromResultStripsOpencodeHeader() {
        val result = "OpenCode task complete in 42s (session_id=ses_1); tokens=100, cost=$0.0.\n\nDone: file add ho gayi."
        assertEquals("Done: file add ho gayi.", OpenCodeLiveCore.answerFromResult(result))
        assertEquals("plain answer", OpenCodeLiveCore.answerFromResult("plain answer"))
        assertEquals("", OpenCodeLiveCore.answerFromResult("   "))
    }

    @Test
    fun cleanLineFlattensAndTruncates() {
        assertEquals("a b c", OpenCodeLiveCore.cleanLine("  a\n b\tc  ", 20))
        assertEquals("abcd…", OpenCodeLiveCore.cleanLine("abcdef", 5))
    }

    @Test
    fun fallbackModelsPutsRequestedFirstAndDedupes() {
        val free = listOf("opencode/a-free", "opencode/b-free", "opencode/a-free")
        assertEquals(
            listOf("opencode/custom", "opencode/a-free", "opencode/b-free"),
            OpenCodeLiveCore.fallbackModels(" opencode/custom ", free)
        )
        assertEquals(
            listOf("opencode/b-free", "opencode/a-free"),
            OpenCodeLiveCore.fallbackModels("opencode/b-free", free)
        )
        assertEquals(
            listOf("opencode/a-free", "opencode/b-free"),
            OpenCodeLiveCore.fallbackModels("   ", free)
        )
        assertEquals(emptyList<String>(), OpenCodeLiveCore.fallbackModels("", emptyList()))
    }

    @Test
    fun liveStoreTracksRunUntilFinishAndDismiss() {
        OpenCodeLive.resetForTest()
        OpenCodeLive.start(11, "Website banao", "opencode/free", "/home/nova", now = 1000L)
        var st = OpenCodeLive.state()!!
        assertTrue(st.active)
        assertEquals(11, st.jobId)
        assertTrue(OpenCodeLive.isCurrent(11))
        assertEquals(1, st.lines.size)

        val snap = OpenCodeLiveCore.Snapshot(
            exists = true,
            steps = 2,
            tools = 3,
            errors = 1,
            tokens = 500L,
            sessionId = "ses_9",
            status = "Fix ho gaya ✓",
            answer = "Kaam almost done",
            events = listOf(
                OpenCodeLiveCore.Event("cmd", "> ls"),
                OpenCodeLiveCore.Event("error", "Command fail: exit 1"),
                OpenCodeLiveCore.Event("fixed", "Fix ho gaya: ls")
            )
        )
        OpenCodeLive.ingest(11, snap)
        st = OpenCodeLive.state()!!
        assertEquals(2, st.steps)
        assertEquals(3, st.tools)
        assertEquals(1, st.errors)
        assertEquals(500L, st.tokens)
        assertEquals("ses_9", st.sessionId)
        assertEquals("Fix ho gaya ✓", st.status)
        assertEquals("Kaam almost done", st.answer)
        assertEquals(3, st.lines.size)

        OpenCodeLive.finish(
            jobId = 11,
            ok = true,
            stopped = false,
            result = "OpenCode task complete in 9s.\n\nFinal answer",
            error = "",
            sessionId = "ses_9",
            snap = snap,
            answer = "Kaam ho gaya",
            now = 5000L
        )
        st = OpenCodeLive.state()!!
        assertFalse(st.active)
        assertEquals(true, st.ok)
        assertEquals(false, st.stopped)
        assertEquals(5000L, st.finishedAt)
        assertEquals("Kaam ho gaya", st.answer)
        assertEquals("Kaam ho gaya ✓", st.status)
        assertEquals("done", st.lines.last().kind)

        OpenCodeLive.dismiss()
        assertNull(OpenCodeLive.state())
    }

    @Test
    fun liveStoreIgnoresEventsFromOldJob() {
        OpenCodeLive.resetForTest()
        OpenCodeLive.start(21, "Old task", "m", "/home/nova", now = 100L)
        OpenCodeLive.start(22, "New task", "m", "/home/nova", now = 200L)
        assertFalse(OpenCodeLive.isCurrent(21))
        assertTrue(OpenCodeLive.isCurrent(22))

        OpenCodeLive.ingest(21, OpenCodeLiveCore.Snapshot(exists = true, steps = 9, status = "old"))
        var st = OpenCodeLive.state()!!
        assertEquals(22, st.jobId)
        assertEquals(0, st.steps)
        assertEquals("New task", st.task)

        OpenCodeLive.finish(21, true, false, "done", "", "ses_old")
        st = OpenCodeLive.state()!!
        assertTrue(st.active)
        assertEquals(22, st.jobId)

        OpenCodeLive.finish(22, false, false, "", "Command fail: exit 1", "ses_new", now = 900L)
        st = OpenCodeLive.state()!!
        assertFalse(st.active)
        assertEquals(false, st.ok)
        assertEquals("Command fail: exit 1", st.lastError)
        assertEquals("FAILED", OpenCodeLiveCore.badgeLabel(st.active, st.ok, st.stopped))
        assertEquals("fail", st.lines.last().kind)
    }

    @Test
    fun liveStoreRecordsStoppedState() {
        OpenCodeLive.resetForTest()
        OpenCodeLive.start(31, "Long task", "m", "/home/nova", now = 10L)
        OpenCodeLive.finish(31, false, true, "", "", "", now = 60L)
        val st = OpenCodeLive.state()!!
        assertFalse(st.active)
        assertTrue(st.stopped)
        assertEquals("Stop kar diya gaya", st.status)
        assertEquals("STOPPED", OpenCodeLiveCore.badgeLabel(st.active, st.ok, st.stopped))
    }
}
