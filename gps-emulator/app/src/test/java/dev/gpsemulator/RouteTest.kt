package dev.gpsemulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTest {
    private val a = GeoPoint(0.0, 0.0)
    private val b = GeoPoint(0.0, 1.0) // ~111.2 km east of a along the equator

    @Test fun distanceAlongEquatorMatchesOneDegree() {
        assertEquals(111_195.0, Geo.distance(a, b), 5.0)
    }

    @Test fun bearingCardinalDirections() {
        assertEquals(90.0, Geo.bearing(a, b), 1e-9)
        assertEquals(0.0, Geo.bearing(a, GeoPoint(1.0, 0.0)), 1e-9)
        assertEquals(270.0, Geo.bearing(b, a), 1e-9)
        assertEquals(180.0, Geo.bearing(GeoPoint(1.0, 0.0), a), 1e-9)
    }

    @Test fun interpolateCrossesAntimeridianShortWay() {
        val p = Geo.interpolate(GeoPoint(0.0, 179.0), GeoPoint(0.0, -179.0), 0.5)
        assertEquals(180.0, Math.abs(p.lon), 1e-9)
    }

    @Test fun playerMovesAtConstantSpeed() {
        val player = RoutePlayer(listOf(a, b), speedMps = 100.0, loop = false)
        val half = player.totalLengthM / 2 / 100.0
        val fix = player.fixAt(half)
        assertEquals(0.5, fix.point.lon, 1e-6)
        assertEquals(90f, fix.bearingDeg, 1e-3f)
        assertEquals(100f, fix.speedMps, 1e-6f)
        assertFalse(fix.finished)
    }

    @Test fun playerStopsAtEndWithoutLoop() {
        val player = RoutePlayer(listOf(a, b), speedMps = 100.0, loop = false)
        val fix = player.fixAt(1e9)
        assertEquals(b, fix.point)
        assertEquals(0f, fix.speedMps)
        assertTrue(fix.finished)
    }

    @Test fun loopDrivesBackToStartAndRepeats() {
        val player = RoutePlayer(listOf(a, b), speedMps = 100.0, loop = true)
        val oneWay = player.totalLengthM / 2 / 100.0
        // Three quarters through the closed loop a->b->a: heading west, halfway back.
        val back = player.fixAt(oneWay * 1.5)
        assertEquals(0.5, back.point.lon, 1e-6)
        assertEquals(270f, back.bearingDeg, 1e-3f)
        // Second lap behaves like the first.
        assertEquals(player.fixAt(oneWay * 0.25).point.lon, player.fixAt(oneWay * 2.25).point.lon, 1e-6)
        assertFalse(player.fixAt(1e9).finished)
    }

    @Test fun duplicatePointsAreSkipped() {
        val player = RoutePlayer(listOf(a, a, b), speedMps = 100.0, loop = false)
        assertEquals(90f, player.fixAt(0.0).bearingDeg, 1e-3f)
        assertEquals(0.5, player.fixAt(player.totalLengthM / 200.0).point.lon, 1e-6)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSinglePoint() { RoutePlayer(listOf(a), 10.0, false) }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsIdenticalPoints() { RoutePlayer(listOf(a, a), 10.0, false) }

    @Test fun parserHandlesCommentsBlanksAndAltitude() {
        val pts = RouteParser.parse("# header\n\n 25.1, 55.2 \n25.3;55.4;12.5\n")
        assertEquals(listOf(GeoPoint(25.1, 55.2), GeoPoint(25.3, 55.4, 12.5)), pts)
    }

    @Test fun parserReportsLineNumbers() {
        val e = runCatching { RouteParser.parse("25,55\n95,55") }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(e!!.message!!.startsWith("Line 2"))
        val e2 = runCatching { RouteParser.parse("25,abc") }.exceptionOrNull()
        assertTrue(e2!!.message!!.contains("not a number"))
    }
}
