package com.batraamul.cycling.ui.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.batraamul.cycling.BuildConfig
import com.batraamul.cycling.core.GpsFix
import com.batraamul.cycling.core.LatLon
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File

/*
 * MAPS (since v1.3.0)
 *
 * osmdroid draws "slippy map" tiles: the world is cut into 256-pixel squares per zoom level, each
 * downloaded from a tile server by its zoom/x/y number and cached on the phone.
 *   - Satellite: Esri World Imagery (aerial photos), with Esri's road and place-name layers on top.
 *   - Street:    OpenStreetMap's standard map.
 * Neither needs an API key or account. Tiles are only downloaded while a map is on screen; already
 * seen areas load from the cache (capped at 200 MB in the app's cache folder, which Android may clear).
 * Without internet the map shows a grey grid but your route lines are still drawn.
 */

enum class MapStyle(val label: String, val icon: String) { SATELLITE("Satellite", "🛰"), STREET("Street", "🗺") }

object MapSetup {
    private var done = false

    fun init(context: Context) {
        if (done) return
        Configuration.getInstance().apply {
            userAgentValue = "${BuildConfig.APPLICATION_ID}/${BuildConfig.VERSION_NAME} (github.com/batraamul/Cycling)"
            osmdroidBasePath = File(context.filesDir, "osmdroid")
            osmdroidTileCache = File(context.cacheDir, "osmdroid-tiles")
            tileFileSystemCacheMaxBytes = 200L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 160L * 1024 * 1024
        }
        done = true
    }

    fun style(context: Context): MapStyle =
        runCatching { MapStyle.valueOf(prefs(context).getString("style", null) ?: "") }.getOrDefault(MapStyle.SATELLITE)

    fun setStyle(context: Context, s: MapStyle) = prefs(context).edit { putString("style", s.name) }

    private fun prefs(c: Context) = c.getSharedPreferences("map", Context.MODE_PRIVATE)
}

/** Esri ArcGIS tiles use zoom/y/x order (OpenStreetMap uses zoom/x/y). */
private class EsriTiles(name: String, service: String, maxZoom: Int, copyright: String) :
    OnlineTileSourceBase(name, 0, maxZoom, 256, "", arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/$service/MapServer/tile/"), copyright) {
    override fun getTileURLString(index: Long): String =
        "$baseUrl${MapTileIndex.getZoom(index)}/${MapTileIndex.getY(index)}/${MapTileIndex.getX(index)}"
}

private val ESRI_IMAGERY = EsriTiles("EsriWorldImagery", "World_Imagery", 19, "Imagery © Esri, Maxar, Earthstar Geographics")
private val ESRI_ROADS = EsriTiles("EsriTransport", "Reference/World_Transportation", 19, "© Esri")
private val ESRI_LABELS = EsriTiles("EsriPlaces", "Reference/World_Boundaries_and_Places", 19, "© Esri")

/** One line on the map. [points] are drawn joined; use several lines for gaps. */
data class MapLine(val points: List<LatLon>, val color: Color, val widthDp: Float = 6f, val dashed: Boolean = false, val outline: Boolean = true)

data class MapMarker(val at: LatLon, val label: String, val color: Color, val sizeDp: Float = 30f)

/** Splits a recorded route into lines at pause/restart gaps, optionally coloured by speed. */
fun recordedLines(points: List<GpsFix>, segments: List<Int>?, color: Color, bySpeed: Boolean = false): List<MapLine> {
    if (points.size < 2) return emptyList()
    if (!bySpeed) {
        val out = ArrayList<MapLine>(); var cur = ArrayList<LatLon>()
        points.forEachIndexed { i, p ->
            if (i > 0 && segments != null && segments[i] != segments[i - 1]) { if (cur.size > 1) out += MapLine(cur, color); cur = ArrayList() }
            cur += LatLon(p.lat, p.lon)
        }
        if (cur.size > 1) out += MapLine(cur, color)
        return out
    }
    // Speed colouring: slowest 10 % red → yellow → fastest 10 % green; consecutive points of the same colour share one line.
    val speeds = points.mapIndexed { i, p ->
        p.speedMps?.toDouble() ?: if (i == 0) 0.0 else {
            val a = points[i - 1]; val dt = (p.timeMs - a.timeMs) / 1000.0
            if (dt > 0) com.batraamul.cycling.core.Geo.distanceM(a.lat, a.lon, p.lat, p.lon) / dt else 0.0
        }
    }
    val sorted = speeds.filter { it > 0.5 }.sorted()
    val lo = sorted.getOrElse((sorted.size * 0.1).toInt()) { 0.0 }; val hi = sorted.getOrElse((sorted.size * 0.9).toInt()) { 1.0 }
    fun bucket(s: Double) = (((s - lo) / (hi - lo).coerceAtLeast(0.1)).coerceIn(0.0, 1.0) * 6).toInt()
    val out = ArrayList<MapLine>()
    var cur = arrayListOf(LatLon(points[0].lat, points[0].lon)); var curB = bucket(speeds.getOrElse(1) { 0.0 })
    for (i in 1 until points.size) {
        val p = LatLon(points[i].lat, points[i].lon)
        if (segments != null && segments[i] != segments[i - 1]) {
            if (cur.size > 1) out += MapLine(cur, speedColor(curB / 6.0)); cur = arrayListOf(p); continue
        }
        val b = bucket(speeds[i])
        cur += p
        if (b != curB) { out += MapLine(cur, speedColor(curB / 6.0)); cur = arrayListOf(p); curB = b }
    }
    if (cur.size > 1) out += MapLine(cur, speedColor(curB / 6.0))
    return out
}

/** 0 = slow (red) … 1 = fast (green). */
fun speedColor(f: Double): Color {
    val red = Color(0xFFE53935); val yellow = Color(0xFFFFC107); val green = Color(0xFF2E9E5B)
    return if (f < 0.5) lerp(red, yellow, (f * 2).toFloat()) else lerp(yellow, green, ((f - 0.5) * 2).toFloat())
}

/**
 * An OpenStreetMap / satellite map in Compose. [fitKey] changes → the view zooms to fit [fitPoints]
 * once; while [followPosition] is true it keeps [position] centred.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun OsmMap(
    modifier: Modifier = Modifier,
    lines: List<MapLine> = emptyList(),
    markers: List<MapMarker> = emptyList(),
    position: LatLon? = null,
    followPosition: Boolean = false,
    fitPoints: List<LatLon> = emptyList(),
    fitKey: Any? = null,
    initialCenter: LatLon? = null,
    initialZoom: Double = 15.0,
    onTap: ((LatLon) -> Unit)? = null,
    showStyleSwitch: Boolean = true,
) {
    val context = LocalContext.current
    MapSetup.init(context)
    var style by remember { mutableStateOf(MapSetup.style(context)) }
    val tapHandler by rememberUpdatedState(onTap)
    val density = context.resources.displayMetrics.density

    val map = remember {
        MapView(context).apply {
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            minZoomLevel = 3.0; maxZoomLevel = 19.0
            controller.setZoom(initialZoom)
            controller.setCenter(GeoPoint((initialCenter ?: LatLon(28.6139, 77.2090)).lat, (initialCenter ?: LatLon(28.6139, 77.2090)).lon))
            // A map inside a scrolling screen: let the map, not the page, handle the finger.
            setOnTouchListener { v, e -> if (e.action == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true); false }
            overlays += MapEventsOverlay(object : MapEventsReceiver {
                override fun singleTapConfirmedHelper(p: GeoPoint): Boolean { tapHandler?.invoke(LatLon(p.latitude, p.longitude)); return tapHandler != null }
                override fun longPressHelper(p: GeoPoint) = false
            })
        }
    }
    val labelLayers = remember {
        listOf(ESRI_ROADS, ESRI_LABELS).map { src ->
            TilesOverlay(MapTileProviderBasic(context, src), context).apply { loadingBackgroundColor = android.graphics.Color.TRANSPARENT; loadingLineColor = android.graphics.Color.TRANSPARENT }
        }
    }
    val copyright = remember { CopyrightOverlay(context) }
    val drawn = remember { ArrayList<Overlay>() }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) { Lifecycle.Event.ON_RESUME -> map.onResume(); Lifecycle.Event.ON_PAUSE -> map.onPause(); else -> Unit }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); map.onDetach() }
    }

    LaunchedEffect(style) {
        map.setTileSource(if (style == MapStyle.SATELLITE) ESRI_IMAGERY else TileSourceFactory.MAPNIK)
        map.overlays.removeAll(labelLayers.toSet()); map.overlays.remove(copyright)
        if (style == MapStyle.SATELLITE) map.overlays.addAll(1, labelLayers)
        map.overlays += copyright
        map.invalidate()
    }

    LaunchedEffect(fitKey) {
        if (fitPoints.size >= 2) {
            val box = BoundingBox.fromGeoPointsSafe(fitPoints.map { GeoPoint(it.lat, it.lon) })
            val fit = { map.zoomToBoundingBox(box.increaseByScale(1.15f), false, (24 * density).toInt()) }
            if (map.isLayoutOccurred) fit() else map.addOnFirstLayoutListener { _, _, _, _, _ -> fit() }
        } else if (fitPoints.size == 1) map.controller.setCenter(GeoPoint(fitPoints[0].lat, fitPoints[0].lon))
    }

    LaunchedEffect(position, followPosition) {
        if (followPosition && position != null) map.controller.animateTo(GeoPoint(position.lat, position.lon))
    }

    Box(modifier.clip(RoundedCornerShape(18.dp))) {
        AndroidView(factory = { map }, update = { m ->
            m.overlays.removeAll(drawn.toSet()); drawn.clear()
            for (l in lines) {
                if (l.points.size < 2) continue
                val pts = l.points.map { GeoPoint(it.lat, it.lon) }
                if (l.outline) drawn += Polyline(m).apply {
                    setPoints(pts); outlinePaint.color = android.graphics.Color.WHITE
                    outlinePaint.strokeWidth = (l.widthDp + 3.5f) * density; outlinePaint.strokeCap = Paint.Cap.ROUND; outlinePaint.alpha = 210
                    infoWindow = null
                }
                drawn += Polyline(m).apply {
                    setPoints(pts); outlinePaint.color = l.color.toArgb(); outlinePaint.strokeWidth = l.widthDp * density
                    outlinePaint.strokeCap = Paint.Cap.ROUND; outlinePaint.strokeJoin = Paint.Join.ROUND
                    if (l.dashed) outlinePaint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(18 * density, 10 * density), 0f)
                    infoWindow = null
                }
            }
            for (mk in markers) drawn += Marker(m).apply {
                this.position = GeoPoint(mk.at.lat, mk.at.lon)
                icon = badge(context, mk.label, mk.color, mk.sizeDp)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                infoWindow = null
                setOnMarkerClickListener { _, _ -> true }
            }
            position?.let { p ->
                drawn += Marker(m).apply {
                    this.position = GeoPoint(p.lat, p.lon); icon = youAreHere(context); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    infoWindow = null; setOnMarkerClickListener { _, _ -> true }
                }
            }
            val insertAt = m.overlays.indexOf(copyright).let { if (it < 0) m.overlays.size else it }
            m.overlays.addAll(insertAt, drawn)
            m.invalidate()
        }, modifier = Modifier.matchParentSize())

        if (showStyleSwitch) {
            Column(Modifier.align(Alignment.TopEnd).padding(10.dp)) {
                MapStyle.entries.forEach { s ->
                    val on = s == style
                    Text("${s.icon} ${s.label}",
                        color = if (on) Color.White else Color(0xFF111111), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(50))
                            .background(if (on) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.92f))
                            .border(1.dp, Color.Black.copy(alpha = 0.15f), RoundedCornerShape(50))
                            .clickable { style = s; MapSetup.setStyle(context, s) }
                            .padding(horizontal = 12.dp, vertical = 8.dp))
                }
            }
        }
    }
}

/** A round coloured badge with a short label (waypoint number, S, F). */
private fun badge(context: Context, label: String, color: Color, sizeDp: Float): BitmapDrawable {
    val d = context.resources.displayMetrics.density
    val px = (sizeDp * d).toInt()
    val bmp = createBitmap(px, px)
    val c = android.graphics.Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE; c.drawCircle(px / 2f, px / 2f, px / 2f, p)
    p.color = color.toArgb(); c.drawCircle(px / 2f, px / 2f, px / 2f - 2.5f * d, p)
    p.color = android.graphics.Color.WHITE; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD
    p.textSize = px * (if (label.length > 2) 0.32f else 0.46f)
    c.drawText(label, px / 2f, px / 2f - (p.descent() + p.ascent()) / 2, p)
    return bmp.toDrawable(context.resources)
}

/** Blue "you are here" dot with a white ring and a soft halo. */
private fun youAreHere(context: Context): BitmapDrawable {
    val d = context.resources.displayMetrics.density
    val px = (34 * d).toInt()
    val bmp = createBitmap(px, px)
    val c = android.graphics.Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = 0x552196F3; c.drawCircle(px / 2f, px / 2f, px / 2f, p)
    p.color = android.graphics.Color.WHITE; c.drawCircle(px / 2f, px / 2f, 9 * d, p)
    p.color = 0xFF1E88E5.toInt(); c.drawCircle(px / 2f, px / 2f, 6.5f * d, p)
    return bmp.toDrawable(context.resources)
}
