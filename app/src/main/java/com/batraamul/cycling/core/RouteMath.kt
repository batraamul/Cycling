package com.batraamul.cycling.core

import kotlin.math.cos
import kotlin.math.roundToLong

/** A plain map coordinate (no Android or map-library classes, so the maths can be unit-tested). */
data class LatLon(val lat: Double, val lon: Double)

/**
 * Google's "encoded polyline" format: a list of coordinates as a short text string.
 * OSRM can return its route in this format (precision 6 = "polyline6"), and the app stores planned
 * routes in it too — a 20 km route is a few kilobytes of text instead of thousands of rows.
 *
 * Each value is the DIFFERENCE from the previous point, multiplied by 10^precision, zig-zag
 * encoded (so negatives become positive) and written 5 bits per character.
 */
object PolylineCodec {
    fun encode(points: List<LatLon>, precision: Int = 6): String {
        val factor = Math.pow(10.0, precision.toDouble())
        val sb = StringBuilder()
        var pLat = 0L; var pLon = 0L
        for (p in points) {
            val lat = (p.lat * factor).roundToLong(); val lon = (p.lon * factor).roundToLong()
            writeValue(sb, lat - pLat); writeValue(sb, lon - pLon)
            pLat = lat; pLon = lon
        }
        return sb.toString()
    }

    fun decode(encoded: String, precision: Int = 6): List<LatLon> {
        val factor = Math.pow(10.0, precision.toDouble())
        val out = ArrayList<LatLon>()
        var i = 0; var lat = 0L; var lon = 0L
        while (i < encoded.length) {
            val (dLat, i1) = readValue(encoded, i); i = i1
            if (i >= encoded.length) throw IllegalArgumentException("Truncated polyline")
            val (dLon, i2) = readValue(encoded, i); i = i2
            lat += dLat; lon += dLon
            out += LatLon(lat / factor, lon / factor)
        }
        return out
    }

    private fun writeValue(sb: StringBuilder, v: Long) {
        var n = if (v < 0) (v shl 1).inv() else v shl 1
        while (n >= 0x20) { sb.append(((0x20 or (n and 0x1f).toInt()) + 63).toChar()); n = n shr 5 }
        sb.append((n + 63).toInt().toChar())
    }

    private fun readValue(s: String, start: Int): Pair<Long, Int> {
        var result = 0L; var shift = 0; var i = start
        while (true) {
            if (i >= s.length) throw IllegalArgumentException("Truncated polyline")
            val b = s[i++].code - 63
            result = result or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) break
        }
        return (if (result and 1L != 0L) (result shr 1).inv() else result shr 1) to i
    }
}

object RouteGeometry {
    fun lengthM(points: List<LatLon>): Double =
        points.zipWithNext().sumOf { (a, b) -> Geo.distanceM(a.lat, a.lon, b.lat, b.lon) }

    /** Distance from the start of the route to each point. */
    fun cumulative(points: List<LatLon>): DoubleArray {
        val c = DoubleArray(points.size)
        for (i in 1 until points.size) c[i] = c[i - 1] + Geo.distanceM(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
        return c
    }

    /** Projection of [p] onto segment a→b, on a local flat grid (accurate to centimetres over a few km). */
    data class Projection(val distanceM: Double, val t: Double)

    fun project(p: LatLon, a: LatLon, b: LatLon): Projection {
        val k = cos(Math.toRadians(a.lat)) * M_PER_DEG
        val ax = 0.0; val ay = 0.0
        val bx = (b.lon - a.lon) * k; val by = (b.lat - a.lat) * M_PER_DEG
        val px = (p.lon - a.lon) * k; val py = (p.lat - a.lat) * M_PER_DEG
        val len2 = bx * bx + by * by
        val t = if (len2 < 1e-9) 0.0 else ((px - ax) * bx + (py - ay) * by) / len2
        val tc = t.coerceIn(0.0, 1.0)
        val dx = px - tc * bx; val dy = py - tc * by
        return Projection(Math.sqrt(dx * dx + dy * dy), tc)
    }

    private const val M_PER_DEG = 111_194.9
}

/**
 * Follows a rider along a planned route. Pure logic: give it positions, it returns progress and
 * events (waypoint reached, off route, back on route, arrived). The tracking service turns the
 * events into vibration and spoken alerts.
 *
 * Matching: the position is projected onto the nearest route segment. The search first looks just
 * ahead of the last matched segment, so a route that passes the same road twice (out-and-back) is
 * followed in order instead of jumping to the later pass.
 */
class RouteNavigator(
    private val geometry: List<LatLon>,
    waypoints: List<LatLon>,
    private val offRouteM: Double = 50.0,
    private val backOnRouteM: Double = 30.0,
    private val offRouteConfirmations: Int = 3,
    private val reachedM: Double = 35.0,
) {
    enum class Event { WAYPOINT_REACHED, OFF_ROUTE, BACK_ON_ROUTE, ARRIVED }

    data class Progress(
        val alongM: Double,
        val totalM: Double,
        val crossTrackM: Double,
        val offRoute: Boolean,
        /** Index (in the waypoint list) of the next waypoint not yet reached; null once arrived. */
        val nextWaypoint: Int?,
        val toNextWaypointM: Double?,
        val arrived: Boolean,
        val events: List<Pair<Event, Int?>>,
    ) {
        val remainingM get() = (totalM - alongM).coerceAtLeast(0.0)
        val fraction get() = if (totalM <= 0) 0.0 else (alongM / totalM).coerceIn(0.0, 1.0)
    }

    private val cum = RouteGeometry.cumulative(geometry)
    val totalM: Double = if (cum.isEmpty()) 0.0 else cum.last()

    /**
     * Distance along the route of each waypoint. Waypoints are snapped in order: each one to the
     * nearest point of the route that comes after the previous waypoint (so the finish of a loop is
     * not mistaken for its start).
     */
    private val waypointAlong: List<Double> = run {
        var prev = 0.0
        waypoints.map { w ->
            var best = Double.MAX_VALUE; var along = prev
            for (i in 0 until geometry.size - 1) {
                val pr = RouteGeometry.project(w, geometry[i], geometry[i + 1])
                val a = cum[i] + pr.t * (cum[i + 1] - cum[i])
                if (a + 1e-6 >= prev && pr.distanceM < best) { best = pr.distanceM; along = a }
            }
            prev = along; along
        }
    }

    private var segment = 0
    private var bestAlong = 0.0
    private var offCount = 0
    private var offRoute = false
    private var nextWp = if (waypoints.size > 1) 1 else 0     // waypoint 0 is the start
    private var arrived = false

    init { require(geometry.size >= 2) { "A route needs at least two points" } }

    /** Resumes progress after the app was restarted mid-ride. */
    fun restore(alongM: Double, nextWaypoint: Int?) {
        bestAlong = alongM
        segment = cum.indexOfLast { it <= alongM }.coerceIn(0, geometry.size - 2)
        nextWp = nextWaypoint ?: waypointAlong.size
        arrived = nextWaypoint == null
    }

    fun update(p: LatLon): Progress {
        val events = ArrayList<Pair<Event, Int?>>()
        // 1. Look a little ahead of where we were; 2. if that is far, search the whole route.
        var (along, cross, seg) = matchWindow(p, segment, segment + 60)
        if (cross > offRouteM) {
            val g = matchGlobal(p)
            if (g.second + 5 < cross) { along = g.first; cross = g.second; seg = g.third }
        }

        if (!offRoute && cross > offRouteM) {
            offCount++
            if (offCount >= offRouteConfirmations) { offRoute = true; events += Event.OFF_ROUTE to null }
        } else if (cross <= offRouteM) offCount = 0
        if (offRoute && cross <= backOnRouteM) { offRoute = false; offCount = 0; events += Event.BACK_ON_ROUTE to null }

        if (!offRoute && cross <= offRouteM) {   // far-away fixes never move progress, even before off-route is confirmed
            segment = seg
            if (along > bestAlong) bestAlong = along
        }

        // Waypoints: reached when close to it, or when progress has clearly passed it on the route.
        while (!arrived && nextWp < waypointAlong.size) {
            val wpAlong = waypointAlong[nextWp]
            val close = Math.abs(bestAlong - wpAlong) <= reachedM && cross <= offRouteM
            if (close || bestAlong > wpAlong + reachedM) {
                val isLast = nextWp == waypointAlong.lastIndex
                if (isLast) { arrived = true; events += Event.ARRIVED to nextWp } else events += Event.WAYPOINT_REACHED to nextWp
                nextWp++
            } else break
        }
        if (!arrived && totalM - bestAlong <= reachedM && cross <= offRouteM) { arrived = true; events += Event.ARRIVED to null }

        val next = if (arrived || nextWp >= waypointAlong.size) null else nextWp
        return Progress(bestAlong, totalM, cross, offRoute, next, next?.let { (waypointAlong[it] - bestAlong).coerceAtLeast(0.0) }, arrived, events)
    }

    /**
     * Matches [p] to the segments [from]..[to]. Among the segments about as close as the nearest one
     * (within GPS noise), the one that continues forward from the progress so far wins — that is what
     * keeps an out-and-back route in order.
     */
    private fun matchWindow(p: LatLon, from: Int, to: Int): Triple<Double, Double, Int> {
        val lo = from.coerceIn(0, geometry.size - 2); val hi = to.coerceIn(0, geometry.size - 2)
        val cands = (lo..hi).map { i ->
            val pr = RouteGeometry.project(p, geometry[i], geometry[i + 1])
            Triple(cum[i] + pr.t * (cum[i + 1] - cum[i]), pr.distanceM, i)
        }
        val nearest = cands.minBy { it.second }
        val forward = cands.filter { it.second <= nearest.second + NOISE_M && it.first >= bestAlong - NOISE_M }.minByOrNull { it.first }
        return forward ?: nearest
    }

    private fun matchGlobal(p: LatLon) = matchWindow(p, 0, geometry.size - 2)

    private companion object { const val NOISE_M = 25.0 }
}

/** Analysis of a recorded route: per-km splits and a smoothed speed profile for charts. */
object RouteAnalysis {
    data class Split(val km: Int, val distanceM: Double, val durationMs: Long) {
        val speedMps get() = if (durationMs <= 0) 0.0 else distanceM / (durationMs / 1000.0)
    }

    /**
     * Splits the route into whole kilometres (the last one may be partial). Time is taken from the GPS
     * timestamps; gaps between segments (pauses) are skipped, so a coffee stop does not slow a split.
     */
    fun splits(points: List<GpsFix>, segments: List<Int>?, factor: Double = 1.0, splitM: Double = 1000.0): List<Split> {
        if (points.size < 2) return emptyList()
        val out = ArrayList<Split>()
        var dist = 0.0; var time = 0L
        for (i in 1 until points.size) {
            if (segments != null && segments[i] != segments[i - 1]) continue
            val a = points[i - 1]; val b = points[i]
            var d = Geo.distanceM(a.lat, a.lon, b.lat, b.lon) * factor
            var dt = (b.timeMs - a.timeMs).coerceAtLeast(0)
            // A long gap with little movement is a stop: do not charge it to the split.
            if (dt > 30_000 && d / (dt / 1000.0) < 0.5) dt = 0
            while (dist + d >= splitM) {
                val part = splitM - dist
                val frac = if (d > 0) part / d else 0.0
                time += (dt * frac).toLong()
                out += Split(out.size + 1, splitM, time)
                d -= part; dt -= (dt * frac).toLong(); dist = 0.0; time = 0
            }
            dist += d; time += dt
        }
        if (dist >= 50) out += Split(out.size + 1, dist, time)
        return out
    }

    /** (distance km, speed m/s) samples, smoothed over ~[windowM] metres, at most [maxSamples] of them. */
    fun speedProfile(points: List<GpsFix>, segments: List<Int>?, factor: Double = 1.0, windowM: Double = 150.0, maxSamples: Int = 160): List<Pair<Double, Double>> {
        if (points.size < 3) return emptyList()
        val dist = DoubleArray(points.size); val speed = DoubleArray(points.size)
        for (i in 1 until points.size) {
            val a = points[i - 1]; val b = points[i]
            val d = if (segments != null && segments[i] != segments[i - 1]) 0.0 else Geo.distanceM(a.lat, a.lon, b.lat, b.lon) * factor
            dist[i] = dist[i - 1] + d
            val dt = (b.timeMs - a.timeMs) / 1000.0
            speed[i] = b.speedMps?.toDouble() ?: if (dt > 0 && d > 0) d / dt else 0.0
        }
        val total = dist.last()
        if (total <= 0) return emptyList()
        val n = maxSamples.coerceAtMost(points.size)
        val out = ArrayList<Pair<Double, Double>>(n)
        var lo = 0; var hi = 0
        for (s in 0 until n) {
            val at = total * s / (n - 1)
            while (lo < points.size - 1 && dist[lo] < at - windowM / 2) lo++
            while (hi < points.size - 1 && dist[hi] < at + windowM / 2) hi++
            var sum = 0.0; var cnt = 0
            for (j in lo..hi) { sum += speed[j]; cnt++ }
            out += (at / 1000.0) to (if (cnt == 0) 0.0 else sum / cnt)
        }
        return out
    }
}

/** Motivation: streaks of days that reached the step goal, and milestone badges. */
object Achievements {
    data class Streak(val current: Int, val best: Int, val todayDone: Boolean)

    /**
     * [stepsByDay] oldest → newest, the last element being today. Today counts towards the current
     * streak only once the goal is reached, but an unfinished today never breaks it.
     */
    fun streak(stepsByDay: List<Long>, goal: Long): Streak {
        if (stepsByDay.isEmpty() || goal <= 0) return Streak(0, 0, false)
        var best = 0; var run = 0
        for (s in stepsByDay) { if (s >= goal) { run++; if (run > best) best = run } else run = 0 }
        val todayDone = stepsByDay.last() >= goal
        var current = 0
        var i = stepsByDay.lastIndex
        if (!todayDone) i--
        while (i >= 0 && stepsByDay[i] >= goal) { current++; i-- }
        return Streak(current, best, todayDone)
    }

    data class Badge(val icon: String, val title: String, val threshold: Double, val unit: String)
    data class BadgeProgress(val earned: List<Badge>, val next: Badge?, val value: Double) {
        val progressToNext: Double get() {
            val n = next ?: return 1.0
            val prev = earned.lastOrNull()?.threshold ?: 0.0
            return ((value - prev) / (n.threshold - prev)).coerceIn(0.0, 1.0)
        }
    }

    val CYCLING_KM = listOf(
        Badge("🚲", "First 10 km", 10.0, "km"), Badge("🥉", "50 km rider", 50.0, "km"), Badge("🥈", "100 km club", 100.0, "km"),
        Badge("🥇", "250 km", 250.0, "km"), Badge("🏅", "500 km", 500.0, "km"), Badge("🏆", "1,000 km", 1000.0, "km"),
        Badge("🌍", "2,500 km", 2500.0, "km"), Badge("🚀", "5,000 km", 5000.0, "km"),
    )
    val STEPS = listOf(
        Badge("👣", "10k steps", 10_000.0, "steps"), Badge("🥾", "100k steps", 100_000.0, "steps"),
        Badge("🏃", "250k steps", 250_000.0, "steps"), Badge("⭐", "500k steps", 500_000.0, "steps"),
        Badge("🌟", "1 million steps", 1_000_000.0, "steps"), Badge("💫", "2.5 million", 2_500_000.0, "steps"),
        Badge("👑", "5 million", 5_000_000.0, "steps"),
    )
    val RUNNING_KM = listOf(
        Badge("👟", "First 5 km", 5.0, "km"), Badge("🎽", "Half marathon total", 21.1, "km"), Badge("🏃", "Marathon total", 42.2, "km"),
        Badge("🔥", "100 km", 100.0, "km"), Badge("🏆", "250 km", 250.0, "km"), Badge("👑", "500 km", 500.0, "km"),
    )

    fun progress(ladder: List<Badge>, value: Double): BadgeProgress {
        val earned = ladder.filter { value >= it.threshold }
        return BadgeProgress(earned, ladder.firstOrNull { value < it.threshold }, value)
    }

    /** Percentage change, or null when there is no previous value to compare with. */
    fun change(current: Double, previous: Double): Double? = if (previous <= 0.0) null else (current - previous) / previous * 100
}
