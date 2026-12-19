package com.batraamul.cycling.integration

import com.batraamul.cycling.core.Geo
import com.batraamul.cycling.core.LatLon
import com.batraamul.cycling.core.RouteGeometry
import com.batraamul.cycling.data.OsrmRouter
import com.batraamul.cycling.data.RouteProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** org.json is part of Android, so this runs under Robolectric. No network is used: responses are canned. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoutingTest {
    private val a = LatLon(28.6139, 77.2090)
    private val b = LatLon(28.6300, 77.2200)
    private val real = javaClass.classLoader!!.getResource("osrm-bike-delhi.json").readText()   // recorded from the real server

    @Test
    fun realOsrmResponseIsDecodedOntoTheRoads() = runBlocking {
        var asked = ""
        val line = OsrmRouter("test") { url, _ -> asked = url; real }.route(listOf(a, b), RouteProfile.BIKE)
        assertTrue(asked.startsWith("https://routing.openstreetmap.de/routed-bike/route/v1/driving/77.209000,28.613900;77.220000,28.630000?"))
        assertTrue(line.snapped)
        assertTrue("many road points", line.geometry.size > 20)
        // The decoded line starts and ends near the tapped points, and its length matches OSRM's distance.
        assertTrue(Geo.distanceM(a.lat, a.lon, line.geometry.first().lat, line.geometry.first().lon) < 300)
        assertTrue(Geo.distanceM(b.lat, b.lon, line.geometry.last().lat, line.geometry.last().lon) < 300)
        assertEquals(line.distanceM, RouteGeometry.lengthM(line.geometry), line.distanceM * 0.02)
    }

    @Test
    fun serverErrorsFallBackToStraightLines() = runBlocking {
        val noNet = OsrmRouter("test") { _, _ -> throw java.io.IOException("offline") }.route(listOf(a, b), RouteProfile.BIKE)
        assertFalse(noNet.snapped); assertEquals(listOf(a, b), noNet.geometry)
        val noRoute = OsrmRouter("test") { _, _ -> """{"code":"NoRoute","message":"Impossible route"}""" }.route(listOf(a, b), RouteProfile.FOOT)
        assertFalse(noRoute.snapped)
        assertEquals(Geo.distanceM(a.lat, a.lon, b.lat, b.lon), noRoute.distanceM, 0.01)
    }

    @Test
    fun straightProfileNeverUsesTheNetwork() = runBlocking {
        val line = OsrmRouter("test") { _, _ -> error("must not be called") }.route(listOf(a, b), RouteProfile.STRAIGHT)
        assertFalse(line.snapped)
        assertTrue(OsrmRouter.url(listOf(a, b), RouteProfile.FOOT).contains("/routed-foot/"))
    }
}
