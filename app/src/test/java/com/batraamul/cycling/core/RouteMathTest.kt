package com.batraamul.cycling.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMathTest {
    private val mPerDegLat = 111_194.9
    private fun north(m: Double, east: Double = 0.0) = LatLon(28.6 + m / mPerDegLat, 77.2 + east / (mPerDegLat * Math.cos(Math.toRadians(28.6))))

    @Test
    fun polylineMatchesGooglesReferenceExample() {
        // The worked example from Google's format documentation (precision 5).
        val pts = listOf(LatLon(38.5, -120.2), LatLon(40.7, -120.95), LatLon(43.252, -126.453))
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", PolylineCodec.encode(pts, 5))
        val back = PolylineCodec.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5)
        assertEquals(pts.size, back.size)
        pts.zip(back).forEach { (a, b) -> assertEquals(a.lat, b.lat, 1e-9); assertEquals(a.lon, b.lon, 1e-9) }
    }

    @Test
    fun polyline6RoundTripsDelhiCoordinates() {
        val pts = (0..50).map { LatLon(28.6139 + it * 0.000123, 77.2090 - it * 0.000077) }
        val back = PolylineCodec.decode(PolylineCodec.encode(pts))
        pts.zip(back).forEach { (a, b) -> assertEquals(a.lat, b.lat, 1e-6); assertEquals(a.lon, b.lon, 1e-6) }
    }

    @Test(expected = IllegalArgumentException::class)
    fun truncatedPolylineIsRejected() { PolylineCodec.decode("_p~iF~ps|U_ulL") }

    @Test
    fun navigatorFollowsTheRouteAndAnnouncesWaypoints() {
        // 2 km straight north, waypoints at 0, 1 km and 2 km.
        val geom = (0..20).map { north(it * 100.0) }
        val nav = RouteNavigator(geom, listOf(north(0.0), north(1000.0), north(2000.0)))
        assertEquals(2000.0, nav.totalM, 2.0)
        val first = nav.update(north(10.0, east = 4.0))
        assertEquals(1, first.nextWaypoint)
        assertEquals(990.0, first.toNextWaypointM!!, 3.0)
        assertFalse(first.offRoute)
        val events = ArrayList<RouteNavigator.Event>()
        var last = first
        for (m in 20..2000 step 20) { last = nav.update(north(m.toDouble(), east = 5.0)); events += last.events.map { it.first } }
        assertEquals(listOf(RouteNavigator.Event.WAYPOINT_REACHED, RouteNavigator.Event.ARRIVED), events)
        assertTrue(last.arrived); assertNull(last.nextWaypoint)
        assertEquals(0.0, last.remainingM, 1.0)
    }

    @Test
    fun offRouteNeedsConfirmationAndThenBackOnRoute() {
        val geom = (0..20).map { north(it * 100.0) }
        val nav = RouteNavigator(geom, listOf(geom.first(), geom.last()))
        nav.update(north(100.0))
        assertTrue("one bad fix is not enough", nav.update(north(200.0, east = 120.0)).events.isEmpty())
        nav.update(north(220.0, east = 130.0))
        val third = nav.update(north(240.0, east = 140.0))
        assertEquals(RouteNavigator.Event.OFF_ROUTE, third.events.single().first)
        assertTrue(third.offRoute)
        assertEquals("progress does not jump while off route", 100.0, third.alongM, 2.0)
        val back = nav.update(north(300.0, east = 10.0))
        assertEquals(RouteNavigator.Event.BACK_ON_ROUTE, back.events.single().first)
        assertEquals(300.0, back.alongM, 2.0)
    }

    @Test
    fun outAndBackRouteIsFollowedInOrder() {
        // 1 km north then back to the start on the same road: the way back must not be matched to the way out.
        val out = (0..10).map { north(it * 100.0) }
        val geom = out + out.reversed().drop(1).map { LatLon(it.lat, it.lon + 0.00003) }
        val nav = RouteNavigator(geom, listOf(geom.first(), north(1000.0), geom.last()))
        for (m in 0..1000 step 50) nav.update(north(m.toDouble()))
        var p = nav.update(north(950.0))
        for (m in 900 downTo 400 step 50) p = nav.update(north(m.toDouble()))
        assertEquals("on the way back, 1.6 km done", 1600.0, p.alongM, 20.0)
        assertEquals(2, p.nextWaypoint)
    }

    @Test
    fun splitsSkipStopsAndCoverTheWholeRide() {
        // 2.5 km at 5 m/s with a 5-minute stop at 1.2 km.
        val pts = ArrayList<GpsFix>(); var t = 0L; var d = 0.0
        while (d <= 2500) {
            val p = north(d); pts += GpsFix(t, p.lat, p.lon, 4f, 5f)
            if (d == 1200.0) { t += 300_000; val q = north(d + 1); pts += GpsFix(t, q.lat, q.lon, 4f, 0f) }
            d += 50; t += 10_000
        }
        val s = RouteAnalysis.splits(pts, null)
        assertEquals(3, s.size)
        assertEquals(200_000.0, s[0].durationMs.toDouble(), 2_000.0)          // 1 km at 5 m/s
        assertEquals("the stop is not in split 2", 200_000.0, s[1].durationMs.toDouble(), 3_000.0)
        assertEquals(500.0, s[2].distanceM, 5.0)
        val prof = RouteAnalysis.speedProfile(pts, null)
        assertEquals(2.5, prof.last().first, 0.05)
        assertTrue(prof.all { it.second in 0.0..6.0 })
    }

    @Test
    fun streakCountsYesterdayWhenTodayIsUnfinished() {
        val g = 7000L
        assertEquals(Achievements.Streak(3, 4, false), Achievements.streak(listOf(8000, 9000, 7100, 7500, 100, 7000, 9000, 7200, 2000), g))
        assertEquals(Achievements.Streak(4, 4, true), Achievements.streak(listOf(0, 7000, 7000, 7000, 7001), g))
        assertEquals(0, Achievements.streak(listOf(7000, 0, 10), g).current)
    }

    @Test
    fun badgesTrackTheNextMilestone() {
        val p = Achievements.progress(Achievements.CYCLING_KM, 75.0)
        assertEquals(listOf("First 10 km", "50 km rider"), p.earned.map { it.title })
        assertEquals("100 km club", p.next!!.title)
        assertEquals(0.5, p.progressToNext, 1e-9)
        assertNull(Achievements.change(10.0, 0.0))
        assertEquals(25.0, Achievements.change(125.0, 100.0)!!, 1e-9)
    }
}
