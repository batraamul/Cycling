package com.batraamul.cycling.data

import com.batraamul.cycling.core.LatLon
import com.batraamul.cycling.core.PolylineCodec
import com.batraamul.cycling.core.RouteGeometry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Road profile used to snap a planned route. */
enum class RouteProfile(val id: String, val label: String) {
    BIKE("bike", "Bicycle roads"),
    FOOT("foot", "Walking / running paths"),
    STRAIGHT("straight", "Straight lines"),
    ;
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id } ?: STRAIGHT }
}

data class RoutedLine(val geometry: List<LatLon>, val distanceM: Double, val durationS: Double?, val snapped: Boolean)

/** Turns tapped waypoints into a line to follow. */
interface Router {
    suspend fun route(waypoints: List<LatLon>, profile: RouteProfile): RoutedLine
}

/**
 * Road routing with OSRM (Open Source Routing Machine) on the free FOSSGIS servers at
 * routing.openstreetmap.de, which offer bicycle and foot profiles built from OpenStreetMap.
 *
 * Only the tapped waypoints are sent — never your recorded rides or location history.
 * If the server cannot be reached (no internet, server busy), the route falls back to straight
 * lines between the waypoints, so planning always works.
 */
class OsrmRouter(
    private val userAgent: String,
    private val fetch: suspend (url: String, userAgent: String) -> String = ::httpGet,
) : Router {
    override suspend fun route(waypoints: List<LatLon>, profile: RouteProfile): RoutedLine {
        if (waypoints.size < 2 || profile == RouteProfile.STRAIGHT) return straight(waypoints)
        return try {
            parse(fetch(url(waypoints, profile), userAgent))
        } catch (e: Exception) {
            straight(waypoints)
        }
    }

    companion object {
        const val MAX_WAYPOINTS = 25

        fun url(waypoints: List<LatLon>, profile: RouteProfile): String {
            val coords = waypoints.take(MAX_WAYPOINTS).joinToString(";") { String.format(Locale.US, "%.6f,%.6f", it.lon, it.lat) }
            val server = if (profile == RouteProfile.FOOT) "routed-foot" else "routed-bike"
            return "https://routing.openstreetmap.de/$server/route/v1/driving/$coords?overview=full&geometries=polyline6&steps=false"
        }

        /** Parses an OSRM /route response. Throws when OSRM reports an error (e.g. a waypoint in the sea). */
        fun parse(json: String): RoutedLine {
            val o = JSONObject(json)
            val code = o.optString("code")
            if (code != "Ok") throw IllegalStateException("OSRM: $code ${o.optString("message")}")
            val r = o.getJSONArray("routes").getJSONObject(0)
            val geom = PolylineCodec.decode(r.getString("geometry"), 6)
            if (geom.size < 2) throw IllegalStateException("OSRM returned an empty route")
            return RoutedLine(geom, r.getDouble("distance"), r.optDouble("duration").takeIf { !it.isNaN() }, snapped = true)
        }

        fun straight(waypoints: List<LatLon>) = RoutedLine(waypoints, RouteGeometry.lengthM(waypoints), null, snapped = false)

        private suspend fun httpGet(url: String, userAgent: String): String = withContext(Dispatchers.IO) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000; c.readTimeout = 15_000
                c.setRequestProperty("User-Agent", userAgent)   // the servers' usage policy asks apps to identify themselves
                val code = c.responseCode
                val body = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code !in 200..299 && !body.startsWith("{")) throw IllegalStateException("HTTP $code")
                body
            } finally { c.disconnect() }
        }
    }
}
