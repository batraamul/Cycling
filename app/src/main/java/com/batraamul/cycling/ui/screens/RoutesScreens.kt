package com.batraamul.cycling.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.LocationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.batraamul.cycling.core.ActivityType
import com.batraamul.cycling.core.GpsFix
import com.batraamul.cycling.core.LatLon
import com.batraamul.cycling.core.PolylineCodec
import com.batraamul.cycling.core.RouteGeometry
import com.batraamul.cycling.data.OsrmRouter
import com.batraamul.cycling.data.PlannedRoute
import com.batraamul.cycling.data.RouteProfile
import com.batraamul.cycling.data.RoutedLine
import com.batraamul.cycling.ui.AppViewModel
import com.batraamul.cycling.ui.Fmt
import com.batraamul.cycling.ui.components.ActionButton
import com.batraamul.cycling.ui.components.AppCard
import com.batraamul.cycling.ui.components.Banner
import com.batraamul.cycling.ui.components.OutlineActionButton
import com.batraamul.cycling.ui.components.RouteCanvas
import com.batraamul.cycling.ui.has
import com.batraamul.cycling.ui.map.MapLine
import com.batraamul.cycling.ui.map.MapMarker
import com.batraamul.cycling.ui.map.OsmMap
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Rough planning speeds for the time estimate. */
private fun planningSpeedKmh(p: RouteProfile) = if (p == RouteProfile.FOOT) 8.0 else 16.0

@Composable
fun RoutesScreen(vm: AppViewModel, onPlan: (Long?) -> Unit, onRideStarted: () -> Unit) {
    val routes by vm.repo.plannedRoutes.collectAsStateWithLifecycle(emptyList())
    val live by vm.live.collectAsStateWithLifecycle()
    var chooseFor by remember { mutableStateOf<PlannedRoute?>(null) }
    var deleteFor by remember { mutableStateOf<PlannedRoute?>(null) }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Routes", style = MaterialTheme.typography.headlineMedium)
            Text("Plan a ride on the map by tapping waypoints, save it, then ride it with live guidance: your position on the route, " +
                "distance to the next waypoint, and a buzz + voice alert at waypoints or if you go off route.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            ActionButton("Plan a new route", onClick = { onPlan(null) }, Modifier.fillMaxWidth(), icon = "🗺")
        }
        if (live.mode.inSession) item {
            Banner("An activity is in progress. Finish it before starting a route.", warning = true)
        }
        if (routes.isEmpty()) item {
            Text("No saved routes yet.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
        }
        items(routes, key = { it.id }) { r ->
            val geom = remember(r.geometry) { runCatching { PolylineCodec.decode(r.geometry) }.getOrDefault(emptyList()) }
            val profile = RouteProfile.of(r.profile)
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("${Fmt.km(r.distanceM, 1)} km · about ${Fmt.durationShort((r.distanceM / 1000 / planningSpeedKmh(profile) * 3_600_000).toLong())} · ${profile.label}",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(10.dp))
                RouteCanvas(geom.map { GpsFix(0, it.lat, it.lon, 5f) }, Modifier.fillMaxWidth().aspectRatio(2.2f))
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Ride", onClick = { chooseFor = r }, Modifier.weight(1.3f), icon = "▶", enabled = !live.mode.inSession, height = 52.dp)
                    OutlineActionButton("Edit", onClick = { onPlan(r.id) }, Modifier.weight(1f), height = 52.dp)
                    OutlineActionButton("Delete", onClick = { deleteFor = r }, Modifier.weight(1f), color = MaterialTheme.colorScheme.error, height = 52.dp)
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }

    chooseFor?.let { r ->
        AlertDialog(
            onDismissRequest = { chooseFor = null },
            title = { Text("Ride “${r.name}” as…") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(ActivityType.CYCLING, ActivityType.RUNNING, ActivityType.JOGGING).forEach { t ->
                        OutlineActionButton("${t.icon}  ${t.label}", onClick = {
                            chooseFor = null
                            vm.rideRoute(r.id, t) { onRideStarted() }
                        }, Modifier.fillMaxWidth(), height = 52.dp)
                    }
                    Text("Walking step counting pauses during the activity, as usual.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { chooseFor = null }) { Text("Cancel") } },
        )
    }
    deleteFor?.let { r ->
        AlertDialog(
            onDismissRequest = { deleteFor = null },
            title = { Text("Delete “${r.name}”?") },
            text = { Text("Only this planned route is deleted. Rides you recorded on it are kept.") },
            confirmButton = { TextButton(onClick = { vm.deleteRoute(r.id); deleteFor = null }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleteFor = null }) { Text("Cancel") } },
        )
    }
}

/** Best-effort starting point for the planner: the phone's last known position (no new GPS fix needed). */
@SuppressLint("MissingPermission")
private fun lastKnown(context: Context): LatLon? {
    if (!context.has(Manifest.permission.ACCESS_FINE_LOCATION) && !context.has(Manifest.permission.ACCESS_COARSE_LOCATION)) return null
    val lm = context.getSystemService(LocationManager::class.java) ?: return null
    val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER) +
        if (android.os.Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER) else emptyList()
    return providers
        .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
        .maxByOrNull { it.time }?.let { LatLon(it.latitude, it.longitude) }
}

@Composable
fun RoutePlannerScreen(vm: AppViewModel, routeId: Long?, onDone: () -> Unit) {
    val context = LocalContext.current
    val waypoints = remember { mutableStateListOf<LatLon>() }
    var profile by remember { mutableStateOf(RouteProfile.BIKE) }
    var line by remember { mutableStateOf<RoutedLine?>(null) }
    var routing by remember { mutableStateOf(false) }
    var existing by remember { mutableStateOf<PlannedRoute?>(null) }
    var loaded by remember { mutableStateOf(routeId == null) }
    var askName by remember { mutableStateOf(false) }
    var fitKey by remember { mutableIntStateOf(0) }
    val start = remember { lastKnown(context) }

    LaunchedEffect(routeId) {
        if (routeId != null) vm.repo.plannedRoute(routeId)?.let { r ->
            existing = r
            profile = RouteProfile.of(r.profile)
            waypoints.clear(); waypoints.addAll(PolylineCodec.decode(r.waypoints))
            line = RoutedLine(PolylineCodec.decode(r.geometry), r.distanceM, null, r.profile != RouteProfile.STRAIGHT.id)
            fitKey++
        }
        loaded = true
    }
    // Re-route whenever the waypoints or the profile change (after a short pause, so quick taps make one request).
    val snapshot = waypoints.toList()
    LaunchedEffect(snapshot, profile, loaded) {
        if (!loaded) return@LaunchedEffect
        if (existing != null && line != null && snapshot == PolylineCodec.decode(existing!!.waypoints) && profile.id == existing!!.profile) return@LaunchedEffect
        if (snapshot.size < 2) { line = null; return@LaunchedEffect }
        delay(450)
        routing = true
        line = vm.router.route(snapshot, profile)
        routing = false
    }

    val primary = MaterialTheme.colorScheme.primary
    val lines = buildList {
        val l = line
        if (l != null) add(MapLine(l.geometry, primary, 6f))
        if (routing || l == null) if (snapshot.size >= 2) add(MapLine(snapshot, primary.copy(alpha = 0.7f), 3f, dashed = true, outline = false))
    }
    val markers = snapshot.mapIndexed { i, p ->
        when {
            i == 0 -> MapMarker(p, "S", Color(0xFF2E9E5B))
            i == snapshot.lastIndex && snapshot.size > 1 -> MapMarker(p, "F", Color(0xFFD9534F))
            else -> MapMarker(p, "$i", Color(0xFF1E88E5), 26f)
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onDone) { Text("‹ Back") }
            Text(if (existing != null) "Edit route" else "Plan a route", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
        }
        OsmMap(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp),
            lines = lines, markers = markers,
            fitPoints = line?.geometry ?: snapshot, fitKey = fitKey,
            initialCenter = start, initialZoom = if (start != null) 15.0 else 12.0,
            onTap = { if (waypoints.size < OsrmRouter.MAX_WAYPOINTS) waypoints.add(it) },
        )
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RouteProfile.entries.forEach { p ->
                    val on = p == profile
                    Text(when (p) { RouteProfile.BIKE -> "🚲 Bike roads"; RouteProfile.FOOT -> "👟 Foot paths"; RouteProfile.STRAIGHT -> "📏 Straight" },
                        color = if (on) Color.White else MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(50))
                            .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { profile = p }.padding(vertical = 10.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            val l = line
            Text(when {
                snapshot.isEmpty() -> "Tap the map to place your start point."
                snapshot.size == 1 -> "Now tap where you want to go. Add as many waypoints as you like (up to ${OsrmRouter.MAX_WAYPOINTS})."
                routing -> "Finding the route along the roads…"
                l == null -> ""
                else -> "${Fmt.km(l.distanceM, 2)} km · about ${Fmt.durationShort((l.distanceM / 1000 / planningSpeedKmh(profile) * 3_600_000).toLong())} · ${snapshot.size} points" +
                    if (!l.snapped && profile != RouteProfile.STRAIGHT) "\n⚠ Couldn't reach the routing service — showing straight lines. Check the internet connection." else ""
            }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineActionButton("Undo", onClick = { if (waypoints.isNotEmpty()) waypoints.removeAt(waypoints.lastIndex) }, Modifier.weight(1f),
                    enabled = waypoints.isNotEmpty(), height = 48.dp)
                OutlineActionButton("Loop", onClick = { waypoints.add(waypoints.first()) }, Modifier.weight(1f),
                    enabled = waypoints.size >= 2 && waypoints.last() != waypoints.first(), height = 48.dp)
                OutlineActionButton("Clear", onClick = { waypoints.clear(); line = null }, Modifier.weight(1f), enabled = waypoints.isNotEmpty(),
                    color = MaterialTheme.colorScheme.error, height = 48.dp)
            }
            ActionButton("Save route", onClick = { askName = true }, Modifier.fillMaxWidth(), icon = "💾",
                enabled = line != null && !routing && snapshot.size >= 2, height = 54.dp)
        }
    }

    if (askName) {
        var name by remember { mutableStateOf(existing?.name ?: "Route ${LocalDate.now().format(DateTimeFormatter.ofPattern("d MMM"))}") }
        AlertDialog(
            onDismissRequest = { askName = false },
            title = { Text("Name this route") },
            text = { OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    val l = line ?: return@TextButton
                    val now = System.currentTimeMillis()
                    vm.saveRoute(PlannedRoute(
                        id = existing?.id ?: 0, name = name.trim(), createdAtMs = existing?.createdAtMs ?: now, updatedAtMs = now,
                        profile = if (l.snapped) profile.id else RouteProfile.STRAIGHT.id,
                        waypoints = PolylineCodec.encode(snapshot), geometry = PolylineCodec.encode(l.geometry),
                        distanceM = if (l.snapped) l.distanceM else RouteGeometry.lengthM(l.geometry),
                    )) { askName = false; onDone() }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { askName = false }) { Text("Cancel") } },
        )
    }
}
