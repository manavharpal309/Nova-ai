package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionCoreTest {

    @Test
    fun parsesNormalizedPoint() {
        val p = VisionCore.parsePoint("""{"found":true,"x":0.42,"y":0.73,"label":"Send button"}""")
        assertTrue(p.found)
        assertEquals(0.42, p.x, 0.0001)
        assertEquals(0.73, p.y, 0.0001)
        assertEquals("Send button", p.label)
    }

    @Test
    fun parsesCodeFencedJsonWithText() {
        val raw = """
            Sure, element yahan hai:
            ```json
            {"found": true, "x": 0.5, "y": 0.25, "label": "  Blue   Send  "}
            ```
        """.trimIndent()
        val p = VisionCore.parsePoint(raw)
        assertTrue(p.found)
        assertEquals(0.5, p.x, 0.0001)
        assertEquals(0.25, p.y, 0.0001)
        assertEquals("Blue Send", p.label)
    }

    @Test
    fun parsesPercentageStrings() {
        val p = VisionCore.parsePoint("""{"found":true,"x":"50%","y":"25%","text":"OK"}""")
        assertTrue(p.found)
        assertEquals(0.5, p.x, 0.0001)
        assertEquals(0.25, p.y, 0.0001)
        assertEquals("OK", p.label)
    }

    @Test
    fun convertsPixelValuesUsingDimensions() {
        val p = VisionCore.parsePoint("""{"found":true,"x":540,"y":1200,"width":1080,"height":2400,"label":"Play"}""")
        assertTrue(p.found)
        assertEquals(0.5, p.x, 0.0001)
        assertEquals(0.5, p.y, 0.0001)
    }

    @Test
    fun convertsThousandGridWithoutDimensions() {
        val p = VisionCore.parsePoint("""{"x":250,"y":750,"label":"Next"}""")
        assertTrue(p.found)
        assertEquals(0.25, p.x, 0.0001)
        assertEquals(0.75, p.y, 0.0001)
    }

    @Test
    fun missingFoundKeyWithCoordinatesIsFound() {
        val p = VisionCore.parsePoint("""{"x":0.1,"y":0.9}""")
        assertTrue(p.found)
        assertEquals("", p.label)
    }

    @Test
    fun reportsNotFound() {
        assertFalse(VisionCore.parsePoint("""{"found":false,"reason":"not visible"}""").found)
        assertFalse(VisionCore.parsePoint("""{"found":false,"x":0.5,"y":0.5}""").found)
        assertFalse(VisionCore.parsePoint("koi object nahi").found)
        assertFalse(VisionCore.parsePoint("").found)
        assertFalse(VisionCore.parsePoint(null).found)
        assertFalse(VisionCore.parsePoint("""{"found":true}""").found)
    }

    @Test
    fun clampsOutOfRangeValues() {
        val low = VisionCore.parsePoint("""{"found":true,"x":-0.4,"y":-2}""")
        assertTrue(low.found)
        assertEquals(0.0, low.x, 0.0001)
        assertEquals(0.0, low.y, 0.0001)
        val high = VisionCore.parsePoint("""{"found":true,"x":3.0,"y":2.5}""")
        assertTrue(high.found)
        assertEquals(1.0, high.x, 0.0001)
        assertEquals(1.0, high.y, 0.0001)
    }

    @Test
    fun convertsToPixelsAndFormatsPoint() {
        val p = VisionCore.Point(true, 0.25, 0.5, "Send")
        val (x, y) = VisionCore.toPixels(p, 1080, 2400)
        assertEquals(270f, x, 0.01f)
        assertEquals(1200f, y, 0.01f)
        assertEquals("\"Send\" @ 25%,50%", VisionCore.pointText(p))
        assertEquals("@ 0%,0%", VisionCore.pointText(VisionCore.Point(true, 0.0, 0.0)))
    }
}
