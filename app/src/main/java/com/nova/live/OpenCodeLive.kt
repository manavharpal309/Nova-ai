package com.nova.live

import java.util.concurrent.CopyOnWriteArrayList

object OpenCodeLive {

    data class Line(val kind: String, val text: String)

    data class State(
        val jobId: Int = 0,
        val task: String = "",
        val model: String = "",
        val workdir: String = "",
        val startedAt: Long = 0L,
        val finishedAt: Long = 0L,
        val active: Boolean = false,
        val ok: Boolean? = null,
        val stopped: Boolean = false,
        val status: String = "OpenCode shuru ho raha hai…",
        val steps: Int = 0,
        val tools: Int = 0,
        val errors: Int = 0,
        val tokens: Long = 0L,
        val costUsd: Double = 0.0,
        val sessionId: String = "",
        val file: String = "",
        val lastError: String = "",
        val answer: String = "",
        val lines: List<Line> = emptyList(),
        val version: Long = 0L
    )

    private const val MAX_LINES = 60
    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var current: State? = null
    private var version = 0L

    fun addListener(listener: () -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun nextVersion(): Long = ++version

    private fun notifyChanged() {
        for (l in listeners) {
            try {
                l()
            } catch (_: Throwable) {
            }
        }
    }

    fun state(): State? = current

    fun isCurrent(jobId: Int): Boolean = synchronized(lock) {
        val st = current ?: return false
        st.jobId == jobId && st.active
    }

    fun start(jobId: Int, task: String, model: String, workdir: String, now: Long = System.currentTimeMillis()) {
        val cleanTask = task.trim()
        synchronized(lock) {
            current = State(
                jobId = jobId,
                task = cleanTask,
                model = model.trim(),
                workdir = workdir.trim(),
                startedAt = now,
                active = true,
                status = "OpenCode shuru ho raha hai…",
                lines = listOf(Line("info", "Task: " + OpenCodeLiveCore.cleanLine(cleanTask, 180))),
                version = nextVersion()
            )
        }
        notifyChanged()
    }

    fun ingest(jobId: Int, snap: OpenCodeLiveCore.Snapshot) {
        synchronized(lock) {
            val cur = current ?: return
            if (cur.jobId != jobId || !cur.active) return
            if (!snap.exists) return
            val lines = ArrayList<Line>()
            for (e in snap.events) lines.add(Line(e.kind, e.text))
            if (snap.stderr.isNotBlank()) {
                val errLines = snap.stderr.lines()
                    .map { stripAnsi(it).trim() }
                    .filter { it.isNotEmpty() }
                    .takeLast(2)
                for (ln in errLines) {
                    val shown = OpenCodeLiveCore.cleanLine(ln, 220)
                    val already = lines.any { it.kind == "error" && it.text.contains(shown.take(50)) }
                    if (!already) lines.add(Line("error", "stderr: $shown"))
                }
            }
            if (lines.isEmpty()) lines.addAll(cur.lines)
            current = cur.copy(
                active = true,
                status = snap.status.ifBlank { cur.status },
                steps = snap.steps,
                tools = snap.tools,
                errors = maxOf(cur.errors, snap.errors),
                tokens = snap.tokens,
                costUsd = snap.costUsd,
                sessionId = snap.sessionId.ifBlank { cur.sessionId },
                file = snap.file.ifBlank { cur.file },
                lastError = snap.lastError.ifBlank { cur.lastError },
                answer = snap.answer.ifBlank { cur.answer },
                lines = lines.takeLast(MAX_LINES),
                version = nextVersion()
            )
        }
        notifyChanged()
    }

    fun finish(
        jobId: Int,
        ok: Boolean,
        stopped: Boolean,
        result: String,
        error: String,
        sessionId: String,
        snap: OpenCodeLiveCore.Snapshot? = null,
        answer: String = "",
        now: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            val cur = current ?: return
            if (cur.jobId != jobId) return
            val finalStatus = when {
                stopped -> "Stop kar diya gaya"
                ok -> "Kaam ho gaya ✓"
                else -> "Fail ho gaya — error aaya"
            }
            val cleanError = OpenCodeLiveCore.cleanLine(error, 600)
            val cleanAnswer = answer.trim().ifBlank {
                snap?.answer.orEmpty().ifBlank {
                    OpenCodeLiveCore.answerFromResult(result)
                }
            }
            val kind = when {
                stopped -> "stop"
                ok -> "done"
                else -> "fail"
            }
            val lines = (cur.lines + Line(kind, finalStatus)).takeLast(MAX_LINES)
            current = cur.copy(
                active = false,
                ok = ok,
                stopped = stopped,
                status = finalStatus,
                finishedAt = now,
                sessionId = sessionId.ifBlank { cur.sessionId },
                lastError = if (ok) cur.lastError else cleanError.ifBlank { cur.lastError },
                answer = cleanAnswer,
                errors = maxOf(cur.errors, snap?.errors ?: 0),
                steps = maxOf(cur.steps, snap?.steps ?: 0),
                tools = maxOf(cur.tools, snap?.tools ?: 0),
                tokens = maxOf(cur.tokens, snap?.tokens ?: 0L),
                costUsd = maxOf(cur.costUsd, snap?.costUsd ?: 0.0),
                lines = lines,
                version = nextVersion()
            )
        }
        notifyChanged()
    }

    fun dismiss() {
        synchronized(lock) {
            if (current == null) return
            current = null
            nextVersion()
        }
        notifyChanged()
    }

    fun resetForTest() {
        synchronized(lock) {
            current = null
            listeners.clear()
        }
    }

    fun stripAnsi(text: String): String =
        text.replace(Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]"), "")
}
