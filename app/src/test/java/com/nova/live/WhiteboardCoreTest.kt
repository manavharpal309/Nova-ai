package com.nova.live

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhiteboardCoreTest {

    @Test
    fun wrapsAndFitsText() {
        assertEquals("hello world\nagain", WhiteboardCore.wrap("hello world again", 11))
        assertEquals("abcdef\nghij", WhiteboardCore.wrap("abcdefghij", 6))
        assertTrue(WhiteboardCore.fit("abcdefghij", 5).endsWith("…"))
        assertEquals("abc", WhiteboardCore.fit("abc", 5))
        assertEquals("", WhiteboardCore.wrap("   ", 10))
    }

    @Test
    fun parsesStructuredSteps() {
        val steps = JSONArray()
            .put(
                JSONObject()
                    .put("title", "Photosynthesis")
                    .put("bullets", JSONArray().put("Plants make food").put("Uses sunlight"))
                    .put("speech", "Photosynthesis me plants sunlight se food banate hain.")
                    .put("equation", "6CO2 + 6H2O -> C6H12O6 + 6O2")
                    .put("draw", "flow: Sun -> Leaf -> Sugar")
            )
            .put(
                JSONObject()
                    .put("title", "Why it matters?")
                    .put("text", "Oxygen release; food chain base")
            )
        val lesson = WhiteboardCore.parseLesson("Photosynthesis", steps)
        assertEquals("Photosynthesis", lesson.title)
        assertEquals(2, lesson.steps.size)
        val first = lesson.steps[0]
        assertEquals("Photosynthesis", first.title)
        assertEquals(listOf("Plants make food", "Uses sunlight"), first.bullets)
        assertTrue(first.speech.contains("sunlight"))
        assertEquals("flow: Sun -> Leaf -> Sugar", first.draw.first())
        assertEquals(1, first.draw.size)
        val second = lesson.steps[1]
        assertEquals(listOf("Oxygen release", "food chain base"), second.bullets)
        assertTrue(second.speech.contains("Why it matters?"))
    }

    @Test
    fun parsesJsonStringAndScriptFallback() {
        val raw = """[{"title":"Speed","bullets":"Distance / time","speech":"Speed equals distance by time"}]"""
        val lesson = WhiteboardCore.parseLesson("Physics", raw)
        assertEquals(1, lesson.steps.size)
        assertEquals("Speed", lesson.steps[0].title)
        assertEquals(listOf("Distance / time"), lesson.steps[0].bullets)

        val script = """
            # Newton's First Law
            - Object rest me rehta hai
            - Ya uniform motion me
            - Jab tak force na lage

            # Inertia
            - Mass ka measure
        """.trimIndent()
        val fromScript = WhiteboardCore.parseLesson("Laws of Motion", null, script)
        assertEquals("Laws of Motion", fromScript.title)
        assertEquals(2, fromScript.steps.size)
        assertEquals("Newton's First Law", fromScript.steps[0].title)
        assertEquals(3, fromScript.steps[0].bullets.size)
        assertEquals("Inertia", fromScript.steps[1].title)
        assertEquals(listOf("Mass ka measure"), fromScript.steps[1].bullets)
    }

    @Test
    fun parsesStepWithoutTitleFromFirstBullet() {
        val lesson = WhiteboardCore.parseLesson(
            "",
            JSONObject().put("bullets", JSONArray().put("Mitochondria").put("Powerhouse of cell"))
        )
        assertEquals(1, lesson.steps.size)
        assertEquals("Mitochondria", lesson.steps[0].title)
        assertEquals(listOf("Powerhouse of cell"), lesson.steps[0].bullets)
        assertEquals("Mitochondria", lesson.title)
    }

    @Test
    fun layoutsTitlesBulletsEquationAndFlowDiagram() {
        val lesson = WhiteboardCore.parseLesson(
            "Photosynthesis",
            JSONArray().put(
                JSONObject()
                    .put("title", "Process")
                    .put("bullets", JSONArray().put("Plants make food").put("Uses sunlight"))
                    .put("equation", "CO2 + H2O -> Sugar")
                    .put("speech", "Yeh process sunlight se chalta hai")
                    .put("draw", JSONArray().put("flow: Sun -> Leaf -> Sugar").put("circle: Oxygen").put("arrow: Energy"))
            )
        )
        val pages = WhiteboardCore.layout(lesson)
        assertEquals(1, pages.size)
        val page = pages[0]
        assertEquals(1, page.total)
        assertEquals("Photosynthesis", page.lessonTitle)
        assertEquals("Yeh process sunlight se chalta hai", page.speech)
        val kinds = page.ops.map { it.kind }
        assertEquals(WhiteboardCore.KIND_HEADER, kinds.first())
        assertTrue(kinds.contains(WhiteboardCore.KIND_TITLE))
        assertEquals(2, kinds.count { it == WhiteboardCore.KIND_BULLET })
        assertTrue(kinds.contains(WhiteboardCore.KIND_EQUATION))
        assertEquals(3, kinds.count { it == WhiteboardCore.KIND_BOX })
        assertEquals(3, kinds.count { it == WhiteboardCore.KIND_ARROW })
        assertEquals(1, kinds.count { it == WhiteboardCore.KIND_CIRCLE })
        for (op in page.ops) {
            assertTrue(op.x >= 0f)
            assertTrue(op.x + op.w <= WhiteboardCore.BOARD_W + 1f)
        }
    }

    @Test
    fun stepsJsonRoundTrips() {
        val lesson = WhiteboardCore.parseLesson(
            "Topic",
            JSONArray().put(JSONObject().put("title", "One").put("bullets", JSONArray().put("Alpha")))
        )
        val json = WhiteboardCore.stepsJson(lesson)
        assertTrue(json.contains("\"title\":\"Topic\""))
        assertTrue(json.contains("\"Alpha\""))
        val again = WhiteboardCore.parseLesson("", json)
        assertEquals("Topic", again.title)
        assertEquals("One", again.steps[0].title)
        assertEquals(listOf("Alpha"), again.steps[0].bullets)
    }

    @Test
    fun makesFlashcardsFromSteps() {
        val lesson = WhiteboardCore.parseLesson(
            "Photosynthesis",
            JSONArray()
                .put(JSONObject().put("title", "Food").put("bullets", JSONArray().put("Glucose").put("Oxygen")))
                .put(JSONObject().put("title", "Site").put("speech", "Chloroplast me hota hai"))
        )
        val cards = WhiteboardCore.flashcards(lesson)
        assertEquals(2, cards.size)
        assertEquals("Food", cards[0].first)
        assertEquals("Glucose • Oxygen", cards[0].second)
        assertEquals("Site", cards[1].first)
        assertEquals("Chloroplast me hota hai", cards[1].second)
    }

    @Test
    fun capsStepsAndHandlesBadInput() {
        val many = JSONArray()
        for (i in 1..25) many.put(JSONObject().put("title", "Step $i"))
        val lesson = WhiteboardCore.parseLesson("Big", many)
        assertEquals(WhiteboardCore.MAX_STEPS, lesson.steps.size)

        val empty = WhiteboardCore.parseLesson("Nothing", null, "")
        assertTrue(empty.steps.isEmpty())
        assertTrue(WhiteboardCore.flashcards(empty).isEmpty())
    }
}
