package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoCoreTest {

    @Test
    fun validCoordsChecksRangeAndFiniteness() {
        assertTrue(GeoCore.validCoords(28.6139, 77.2090))
        assertTrue(GeoCore.validCoords(-90.0, 180.0))
        assertTrue(GeoCore.validCoords(0.0, -180.0))
        assertFalse(GeoCore.validCoords(90.1, 0.0))
        assertFalse(GeoCore.validCoords(0.0, 180.1))
        assertFalse(GeoCore.validCoords(Double.NaN, 0.0))
        assertFalse(GeoCore.validCoords(0.0, Double.POSITIVE_INFINITY))
    }

    @Test
    fun parseCoordsAcceptsCommonForms() {
        assertPoint(28.6139, 77.2090, GeoCore.parseCoords("28.6139,77.2090"))
        assertPoint(28.6139, 77.2090, GeoCore.parseCoords(" 28.6139 , 77.2090 "))
        assertPoint(28.6139, 77.2090, GeoCore.parseCoords("28.6139 77.2090"))
        assertPoint(28.6139, 77.2090, GeoCore.parseCoords("geo:28.6139,77.2090?z=15"))
        assertPoint(-33.8688, 151.2093, GeoCore.parseCoords("(-33.8688, 151.2093)"))
        assertNull(GeoCore.parseCoords(""))
        assertNull(GeoCore.parseCoords("28.6139"))
        assertNull(GeoCore.parseCoords("28.6139,77.2090,3"))
        assertNull(GeoCore.parseCoords("abc,def"))
        assertNull(GeoCore.parseCoords("91,0"))
        assertNull(GeoCore.parseCoords("0,181"))
    }

    private fun assertPoint(lat: Double, lng: Double, p: GeoCore.Point?) {
        assertNotNull(p)
        assertEquals(lat, p!!.lat, 1e-9)
        assertEquals(lng, p.lng, 1e-9)
    }

    @Test
    fun haversineMatchesKnownDistances() {
        val delhiToMumbai = GeoCore.haversineMeters(28.6139, 77.2090, 19.0760, 72.8777)
        assertTrue("got $delhiToMumbai", delhiToMumbai in 1_140_000.0..1_160_000.0)
        val zero = GeoCore.haversineMeters(28.6139, 77.2090, 28.6139, 77.2090)
        assertEquals(0.0, zero, 1e-6)
        val oneDegLat = GeoCore.haversineMeters(0.0, 0.0, 1.0, 0.0)
        assertTrue("got $oneDegLat", oneDegLat in 111_000.0..111_400.0)
        val small = GeoCore.haversineMeters(28.6139, 77.2090, 28.6149, 77.2090)
        assertTrue("got $small", small in 105.0..115.0)
        val antipodal = GeoCore.haversineMeters(0.0, 0.0, 0.0, 180.0)
        assertTrue("got $antipodal", antipodal in 20_000_000.0..20_050_000.0)
    }

    @Test
    fun isInsideRespectsRadius() {
        assertTrue(GeoCore.isInside(28.6139, 77.2090, 28.6139, 77.2090, 25))
        assertTrue(GeoCore.isInside(28.6142, 77.2090, 28.6139, 77.2090, 100))
        assertFalse(GeoCore.isInside(28.6142, 77.2090, 28.6139, 77.2090, 25))
        assertFalse(GeoCore.isInside(19.0760, 72.8777, 28.6139, 77.2090, 10000))
    }

    @Test
    fun distanceTextFormatsMetersAndKm() {
        assertEquals("0 m", GeoCore.distanceText(0.0))
        assertEquals("0 m", GeoCore.distanceText(-5.0))
        assertEquals("95 m", GeoCore.distanceText(94.6))
        assertEquals("999 m", GeoCore.distanceText(999.4))
        assertEquals("1.0 km", GeoCore.distanceText(1000.0))
        assertEquals("2.5 km", GeoCore.distanceText(2500.0))
        assertEquals("0 m", GeoCore.distanceText(Double.NaN))
    }

    @Test
    fun normalizeRadiusAppliesDefaultAndBounds() {
        assertEquals(150, GeoCore.normalizeRadius(0))
        assertEquals(150, GeoCore.normalizeRadius(-10))
        assertEquals(25, GeoCore.normalizeRadius(1))
        assertEquals(25, GeoCore.normalizeRadius(25))
        assertEquals(500, GeoCore.normalizeRadius(500))
        assertEquals(10000, GeoCore.normalizeRadius(999999))
        assertEquals("150 m", GeoCore.radiusLabel(150))
        assertEquals("1.5 km", GeoCore.radiusLabel(1500))
    }

    @Test
    fun normalizeEventMapsAliases() {
        assertEquals("enter", GeoCore.normalizeEvent(""))
        assertEquals("enter", GeoCore.normalizeEvent(null))
        assertEquals("enter", GeoCore.normalizeEvent("Enter"))
        assertEquals("enter", GeoCore.normalizeEvent("pahunchna"))
        assertEquals("exit", GeoCore.normalizeEvent("LEAVE"))
        assertEquals("exit", GeoCore.normalizeEvent("bahar"))
        assertEquals("both", GeoCore.normalizeEvent("change"))
        assertEquals("both", GeoCore.normalizeEvent("enter_exit"))
        assertNull(GeoCore.normalizeEvent("maybe"))
    }

    @Test
    fun shouldFireHandlesTransitions() {
        assertTrue(GeoCore.shouldFire("enter", null, true))
        assertFalse(GeoCore.shouldFire("enter", null, false))
        assertFalse(GeoCore.shouldFire("enter", false, false))
        assertTrue(GeoCore.shouldFire("enter", false, true))
        assertFalse(GeoCore.shouldFire("enter", true, true))
        assertFalse(GeoCore.shouldFire("enter", true, false))

        assertFalse(GeoCore.shouldFire("exit", null, true))
        assertFalse(GeoCore.shouldFire("exit", null, false))
        assertTrue(GeoCore.shouldFire("exit", true, false))
        assertFalse(GeoCore.shouldFire("exit", true, true))
        assertFalse(GeoCore.shouldFire("exit", false, true))

        assertFalse(GeoCore.shouldFire("both", null, false))
        assertTrue(GeoCore.shouldFire("both", null, true))
        assertTrue(GeoCore.shouldFire("both", false, true))
        assertTrue(GeoCore.shouldFire("both", true, false))
        assertFalse(GeoCore.shouldFire("both", true, true))
        assertFalse(GeoCore.shouldFire("both", false, false))
    }

    @Test
    fun stateArrowDescribesChange() {
        assertEquals("entered", GeoCore.stateArrow(null, true))
        assertEquals("outside", GeoCore.stateArrow(null, false))
        assertEquals("exited", GeoCore.stateArrow(true, false))
        assertEquals("entered", GeoCore.stateArrow(false, true))
        assertEquals("inside", GeoCore.stateArrow(true, true))
        assertEquals("still outside", GeoCore.stateArrow(false, false))
    }

    @Test
    fun formatCoordsIsStable() {
        assertEquals("28.61390, 77.20900", GeoCore.formatCoords(28.6139, 77.2090))
        assertEquals("28.6139, 77.2090", GeoCore.coordText(28.6139, 77.2090))
    }
}
