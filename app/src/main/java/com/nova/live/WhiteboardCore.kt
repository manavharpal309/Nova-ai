package com.nova.live

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

object WhiteboardCore {

    const val BOARD_W = 1000f
    const val BOARD_H = 1400f
    const val MAX_STEPS = 16
    const val MAX_BULLETS = 6
    const val MAX_BULLET_CHARS = 160
    const val MAX_SPEECH_CHARS = 600
    const val MAX_TITLE_CHARS = 90
    const val MAX_HINTS = 6

    const val KIND_HEADER = "header"
    const val KIND_TITLE = "title"
    const val KIND_BULLET = "bullet"
    const val KIND_EQUATION = "equation"
    const val KIND_BOX = "box"
    const val KIND_CIRCLE = "circle"
    const val KIND_ARROW = "arrow"
    const val KIND_LINE = "line"

    data class Step(
        val title: String,
        val bullets: List<String>,
        val speech: String,
        val draw: List<String>,
        val equation: String
    )

    data class Lesson(val title: String, val steps: List<Step>)

    data class Op(
        val kind: String,
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val text: String,
        val color: String = "ink"
    )

    data class Page(
        val lessonTitle: String,
        val title: String,
        val ops: List<Op>,
        val speech: String,
        val index: Int,
        val total: Int
    )

    fun clean(raw: String?, max: Int): String =
        raw.orEmpty().replace('\u0000', ' ').replace(Regex("\\s+"), " ").trim().take(max)

    fun wrap(text: String, maxChars: Int): String {
        val cleanText = clean(text, 1200)
        if (cleanText.isEmpty()) return ""
        val max = maxChars.coerceAtLeast(4)
        val out = StringBuilder()
        var lineLen = 0
        for (word in cleanText.split(' ')) {
            if (word.isEmpty()) continue
            if (word.length > max) {
                if (lineLen > 0) {
                    out.append('\n')
                    lineLen = 0
                }
                var i = 0
                while (i < word.length) {
                    val take = minOf(max, word.length - i)
                    out.append(word.substring(i, i + take))
                    i += take
                    lineLen = take
                    if (i < word.length) {
                        out.append('\n')
                        lineLen = 0
                    }
                }
                continue
            }
            if (lineLen > 0 && lineLen + 1 + word.length > max) {
                out.append('\n')
                lineLen = 0
            } else if (lineLen > 0) {
                out.append(' ')
                lineLen++
            }
            out.append(word)
            lineLen += word.length
        }
        return out.toString().trim()
    }

    fun fit(text: String, maxChars: Int): String {
        val c = clean(text, 400)
        return if (c.length <= maxChars) c else c.take((maxChars - 1).coerceAtLeast(1)).trimEnd() + "…"
    }

    private fun str(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            if (o.isNull(k)) continue
            val v = o.optString(k, "").trim()
            if (v.isNotEmpty() && v != "null") return v
        }
        return ""
    }

    private fun rawList(o: JSONObject, vararg keys: String): List<String> {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val v = o.opt(k)
            val out = mutableListOf<String>()
            when (v) {
                is JSONArray -> {
                    for (i in 0 until v.length()) {
                        if (v.isNull(i)) continue
                        val s = v.optString(i, "").trim()
                        if (s.isNotEmpty()) out.add(s)
                    }
                }
                is String -> {
                    for (part in v.split('\n', ';')) {
                        val s = part.trim()
                        if (s.isNotEmpty()) out.add(s)
                    }
                }
                else -> {
                    val s = v?.toString()?.trim().orEmpty()
                    if (s.isNotEmpty()) out.add(s)
                }
            }
            if (out.isNotEmpty()) return out
        }
        return emptyList()
    }

    private fun parseStepObject(o: JSONObject): Step? {
        var title = clean(str(o, "title", "heading", "name", "question"), MAX_TITLE_CHARS)
        var bullets = rawList(o, "bullets", "points", "body", "text", "lines")
            .map { clean(it, MAX_BULLET_CHARS) }
            .filter { it.isNotEmpty() }
            .take(MAX_BULLETS)
        if (title.isEmpty() && bullets.isNotEmpty()) {
            title = clean(bullets.first(), MAX_TITLE_CHARS)
            bullets = bullets.drop(1)
        }
        var speech = clean(str(o, "speech", "say", "narration", "script", "voice"), MAX_SPEECH_CHARS)
        val draw = rawList(o, "draw", "diagram", "drawing", "visual")
            .map { clean(it, 120) }
            .filter { it.isNotEmpty() }
            .take(MAX_HINTS)
        val equation = clean(str(o, "equation", "formula"), 120)
        if (speech.isEmpty()) {
            speech = clean(
                listOf(title, bullets.joinToString(". ")).filter { it.isNotBlank() }.joinToString(". "),
                MAX_SPEECH_CHARS
            )
        }
        if (title.isEmpty() && bullets.isEmpty() && speech.isEmpty() && equation.isEmpty()) return null
        if (title.isEmpty()) title = "Step"
        return Step(title, bullets, speech, draw, equation)
    }

    private fun parseScript(script: String): List<Step> {
        val steps = mutableListOf<Step>()
        var title = ""
        val bullets = mutableListOf<String>()
        fun flush() {
            if (title.isEmpty() && bullets.isEmpty()) return
            val t = title.ifEmpty { clean(bullets.first(), MAX_TITLE_CHARS) }
            val bs = if (title.isEmpty()) bullets.drop(1) else bullets.toList()
            val cleanBs = bs.map { clean(it, MAX_BULLET_CHARS) }.filter { it.isNotEmpty() }.take(MAX_BULLETS)
            val speech = clean(listOf(t, cleanBs.joinToString(". ")).filter { it.isNotBlank() }.joinToString(". "), MAX_SPEECH_CHARS)
            if (t.isNotEmpty()) steps.add(Step(t, cleanBs, speech, emptyList(), ""))
            title = ""
            bullets.clear()
        }
        for (rawLine in script.split('\n')) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                flush()
                continue
            }
            if (line.startsWith("#")) {
                flush()
                title = clean(line.trimStart('#'), MAX_TITLE_CHARS)
                continue
            }
            val bulletPrefix = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")
            if (bulletPrefix) {
                if (title.isEmpty() && bullets.isEmpty()) {
                    val first = clean(line.drop(2), MAX_BULLET_CHARS)
                    if (first.isNotEmpty()) bullets.add(first)
                } else {
                    bullets.add(line.drop(2))
                }
            } else if (title.isEmpty() && bullets.isEmpty()) {
                title = clean(line.trimEnd(':'), MAX_TITLE_CHARS)
            } else {
                flush()
                title = clean(line.trimEnd(':'), MAX_TITLE_CHARS)
            }
            if (steps.size >= MAX_STEPS) break
        }
        flush()
        return steps.take(MAX_STEPS)
    }

    fun parseLesson(titleRaw: String, raw: Any?, script: String = ""): Lesson {
        var title = clean(titleRaw, MAX_TITLE_CHARS)
        val steps = mutableListOf<Step>()
        var plainText = ""
        var arr: JSONArray? = null
        var obj: JSONObject? = null
        when (raw) {
            is JSONArray -> arr = raw
            is JSONObject -> obj = raw
            is String -> {
                val t = raw.trim()
                if (t.startsWith("[")) {
                    try {
                        arr = JSONArray(t)
                    } catch (_: Throwable) {
                        plainText = t
                    }
                } else if (t.startsWith("{")) {
                    try {
                        obj = JSONObject(t)
                    } catch (_: Throwable) {
                        plainText = t
                    }
                } else if (t.isNotEmpty()) {
                    plainText = t
                }
            }
        }
        if (arr != null) {
            for (i in 0 until arr.length()) {
                if (steps.size >= MAX_STEPS) break
                val item = arr.opt(i)
                val step = when (item) {
                    is JSONObject -> parseStepObject(item)
                    is String -> parseStepObject(JSONObject().put("title", item))
                    else -> null
                }
                if (step != null) steps.add(step)
            }
        } else if (obj != null) {
            if (title.isEmpty()) title = clean(str(obj, "title", "topic", "lesson"), MAX_TITLE_CHARS)
            val nested = obj.optJSONArray("steps") ?: obj.optJSONArray("plan") ?: obj.optJSONArray("pages")
            if (nested != null) {
                for (i in 0 until nested.length()) {
                    if (steps.size >= MAX_STEPS) break
                    val item = nested.opt(i)
                    val step = when (item) {
                        is JSONObject -> parseStepObject(item)
                        is String -> parseStepObject(JSONObject().put("title", item))
                        else -> null
                    }
                    if (step != null) steps.add(step)
                }
            } else {
                parseStepObject(obj)?.let { steps.add(it) }
            }
        }
        if (steps.isEmpty()) {
            val text = plainText.ifEmpty { script.trim() }
            if (text.isNotEmpty()) steps.addAll(parseScript(text))
        }
        if (title.isEmpty()) {
            title = steps.firstOrNull()?.title?.let { clean(it, 48) } ?: "Whiteboard Lesson"
        }
        return Lesson(title, steps.take(MAX_STEPS))
    }

    fun stepsJson(lesson: Lesson): String {
        val arr = JSONArray()
        for (s in lesson.steps) {
            arr.put(
                JSONObject()
                    .put("title", s.title)
                    .put("bullets", JSONArray(s.bullets))
                    .put("speech", s.speech)
                    .put("draw", JSONArray(s.draw))
                    .put("equation", s.equation)
            )
        }
        return JSONObject().put("title", lesson.title).put("steps", arr).toString()
    }

    fun flashcards(lesson: Lesson): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        for (s in lesson.steps) {
            val front = clean(s.title.ifBlank { lesson.title }, 280)
            val back = clean(
                if (s.bullets.isNotEmpty()) s.bullets.joinToString(" • ") else s.speech,
                900
            )
            if (front.isNotEmpty() && back.isNotEmpty()) out.add(front to back)
        }
        return out
    }

    fun layout(lesson: Lesson): List<Page> =
        lesson.steps.mapIndexed { index, step -> pageOf(lesson, step, index) }

    private fun pageOf(lesson: Lesson, step: Step, index: Int): Page {
        val ops = mutableListOf<Op>()
        ops.add(Op(KIND_HEADER, 80f, 48f, 700f, 50f, fit(lesson.title, 38), "accent"))
        val titleText = wrap(step.title.ifBlank { "Step ${index + 1}" }, 26)
        val titleLines = titleText.lines().size.coerceAtLeast(1)
        ops.add(Op(KIND_TITLE, 80f, 132f, 840f, titleLines * 62f, titleText, "ink"))
        var y = 140f + titleLines * 62f + 20f
        for (b in step.bullets) {
            val wrapped = wrap("• $b", 42)
            if (wrapped.isEmpty()) continue
            val lines = wrapped.lines().size.coerceAtLeast(1)
            ops.add(Op(KIND_BULLET, 92f, y, 830f, lines * 46f, wrapped, "ink"))
            y += lines * 46f + 12f
        }
        if (step.equation.isNotBlank()) {
            val eq = wrap(step.equation, 32)
            val lines = eq.lines().size.coerceAtLeast(1)
            ops.add(Op(KIND_EQUATION, 120f, y + 6f, 760f, lines * 56f, eq, "green"))
            y += lines * 56f + 24f
        }
        if (step.draw.isNotEmpty()) {
            val top = maxOf(y + 20f, 820f)
            addDrawings(ops, step.draw, top)
        }
        val speech = clean(
            step.speech.ifBlank {
                listOf(step.title, step.bullets.joinToString(". ")).filter { it.isNotBlank() }.joinToString(". ")
            },
            MAX_SPEECH_CHARS
        )
        return Page(
            lessonTitle = lesson.title,
            title = step.title,
            ops = ops,
            speech = speech,
            index = index,
            total = lesson.steps.size
        )
    }

    private fun afterColon(hint: String): String {
        val idx = hint.indexOf(':')
        return if (idx >= 0) hint.substring(idx + 1).trim() else hint.trim()
    }

    private fun addDrawings(ops: MutableList<Op>, hints: List<String>, top: Float) {
        val boxes = mutableListOf<String>()
        val circles = mutableListOf<String>()
        val flows = mutableListOf<List<String>>()
        val arrows = mutableListOf<String>()
        val lines = mutableListOf<String>()
        for (raw in hints.take(MAX_HINTS)) {
            val hint = clean(raw, 120)
            if (hint.isEmpty()) continue
            val lower = hint.lowercase(Locale.ROOT)
            when {
                lower.startsWith("flow:") || lower.startsWith("flow ") -> {
                    val nodes = afterColon(hint).split("->").map { it.trim() }.filter { it.isNotEmpty() }
                    if (nodes.size >= 2) flows.add(nodes.take(4))
                    else if (nodes.size == 1) boxes.add(nodes[0])
                }
                lower.startsWith("box:") || lower.startsWith("box ") -> {
                    val label = afterColon(hint)
                    if (label.isNotEmpty()) boxes.add(label)
                }
                lower.startsWith("circle:") || lower.startsWith("circle ") -> {
                    val label = afterColon(hint)
                    if (label.isNotEmpty()) circles.add(label)
                }
                lower.startsWith("arrow:") || lower.startsWith("arrow ") -> arrows.add(afterColon(hint))
                lower.startsWith("line:") || lower.startsWith("line ") -> lines.add(afterColon(hint))
                hint.contains("->") -> {
                    val nodes = hint.split("->").map { it.trim() }.filter { it.isNotEmpty() }
                    if (nodes.size >= 2) flows.add(nodes.take(4)) else if (nodes.size == 1) boxes.add(nodes[0])
                }
                else -> boxes.add(hint)
            }
        }
        var y = top
        val boxList = boxes.take(6)
        var row = 0
        while (row * 3 < boxList.size) {
            val rowItems = boxList.subList(row * 3, minOf(boxList.size, row * 3 + 3))
            for ((col, label) in rowItems.withIndex()) {
                ops.add(
                    Op(
                        KIND_BOX,
                        70f + col * 300f,
                        y,
                        240f,
                        110f,
                        wrap(label, 13),
                        "accent"
                    )
                )
            }
            y += 140f
            row++
        }
        for (nodes in flows.take(2)) {
            val n = nodes.size
            val gap = 40f
            val bw = minOf(240f, (860f - gap * (n - 1)) / n)
            var x = 70f
            for ((i, label) in nodes.withIndex()) {
                ops.add(Op(KIND_BOX, x, y, bw, 110f, wrap(label, 12), "accent"))
                if (i < n - 1) ops.add(Op(KIND_ARROW, x + bw, y, gap, 110f, "", "accent"))
                x += bw + gap
            }
            y += 140f
        }
        val circleList = circles.take(3)
        if (circleList.isNotEmpty()) {
            for ((col, label) in circleList.withIndex()) {
                ops.add(
                    Op(
                        KIND_CIRCLE,
                        70f + col * 280f,
                        y,
                        170f,
                        170f,
                        wrap(label, 10),
                        "green"
                    )
                )
            }
            y += 190f
        }
        for (label in arrows.take(3)) {
            ops.add(Op(KIND_ARROW, 100f, y, 800f, 60f, fit(label, 60), "accent"))
            y += 78f
        }
        for (label in lines.take(3)) {
            ops.add(Op(KIND_LINE, 100f, y, 800f, 50f, fit(label, 60), "muted"))
            y += 64f
        }
    }
}
