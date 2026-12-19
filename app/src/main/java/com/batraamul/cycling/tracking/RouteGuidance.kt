package com.batraamul.cycling.tracking

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import androidx.core.content.edit
import com.batraamul.cycling.core.LatLon
import com.batraamul.cycling.core.PolylineCodec
import com.batraamul.cycling.core.RouteNavigator
import com.batraamul.cycling.data.PlannedRoute
import com.batraamul.cycling.data.PlannedRouteDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/** What the ride screen shows while following a planned route. */
data class GuidanceStatus(
    val route: PlannedRoute,
    val geometry: List<LatLon>,
    val waypoints: List<LatLon>,
    val progress: RouteNavigator.Progress?,
    val voiceOn: Boolean,
    /** Last spoken / shown instruction, for the on-screen banner. */
    val message: String?,
)

/**
 * Turn-free route guidance: follows the rider along a planned route during a GPS session and
 * announces waypoints, "off route" and arrival by vibration and voice (Android's built-in
 * text-to-speech, which works offline).
 *
 * It listens to the tracking engine's live status, so it keeps working with the screen off for as long
 * as the session's foreground service runs. Which route belongs to which session is saved, so guidance
 * resumes if Android restarts the app mid-ride.
 */
class RouteGuidance(private val context: Context, private val routes: PlannedRouteDao) {
    private val prefs = context.getSharedPreferences("guidance", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val _status = MutableStateFlow<GuidanceStatus?>(null)
    val status: StateFlow<GuidanceStatus?> = _status.asStateFlow()

    private var navigator: RouteNavigator? = null
    private var rideId: Long? = null
    private var lastFixTime = -1L
    private var approachAnnounced = -1
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    /** Attach [routeId] to the session [forRide] (just started). */
    suspend fun start(routeId: Long, forRide: Long) = mutex.withLock {
        prefs.edit { putLong("route", routeId); putLong("ride", forRide); putFloat("along", 0f); putInt("next", 1) }
        load(routeId, forRide, restoreAlong = null, restoreNext = null)
        speak("Route guidance started. ${_status.value?.route?.name ?: ""}.")
    }

    suspend fun stop() = mutex.withLock { clearLocked() }

    fun setVoice(on: Boolean) {
        prefs.edit { putBoolean("voice", on) }
        _status.value = _status.value?.copy(voiceOn = on)
        if (!on) tts?.stop()
    }

    /** Called for every engine status update. */
    suspend fun onLive(s: LiveStatus) = mutex.withLock {
        if (!s.engineRunning) return@withLock          // still starting up: do not mistake that for "session over"
        val ride = s.ride
        if (!s.mode.inSession || ride == null) { if (rideId != null || prefs.contains("ride")) clearLocked(); return@withLock }
        if (navigator == null) {
            // App restarted mid-session: pick guidance up again if it belongs to this ride.
            val savedRide = prefs.getLong("ride", -1)
            if (savedRide != ride.rideId) return@withLock
            load(prefs.getLong("route", -1), ride.rideId, prefs.getFloat("along", 0f).toDouble(), prefs.getInt("next", 1).takeIf { it >= 0 })
            if (navigator == null) return@withLock
        }
        if (ride.rideId != rideId) { clearLocked(); return@withLock }
        val fix = ride.position ?: return@withLock
        if (fix.timeMs == lastFixTime || !s.mode.recordsGps) return@withLock
        lastFixTime = fix.timeMs
        if (fix.accuracyM > 30f) return@withLock     // too vague to judge "off route"
        val nav = navigator ?: return@withLock
        val p = nav.update(LatLon(fix.lat, fix.lon))
        var msg = _status.value?.message
        val wps = _status.value?.waypoints ?: emptyList()
        for ((e, idx) in p.events) {
            msg = when (e) {
                RouteNavigator.Event.WAYPOINT_REACHED -> {
                    vibrate(longArrayOf(0, 180, 120, 180))
                    val next = p.toNextWaypointM?.let { " Next waypoint in ${spokenDistance(it)}." } ?: ""
                    "Waypoint ${idx ?: ""} reached.$next".also { speak(it) }
                }
                RouteNavigator.Event.OFF_ROUTE -> { vibrate(longArrayOf(0, 500, 200, 500, 200, 500)); "You are off the route. Head back to the line.".also { speak(it) } }
                RouteNavigator.Event.BACK_ON_ROUTE -> { vibrate(longArrayOf(0, 120)); "Back on route.".also { speak(it) } }
                RouteNavigator.Event.ARRIVED -> { vibrate(longArrayOf(0, 300, 150, 300, 150, 600)); "You have arrived. Route complete!".also { speak(it) } }
            }
        }
        // Heads-up 200 m before each waypoint.
        val nxt = p.nextWaypoint
        if (nxt != null && nxt != approachAnnounced && (p.toNextWaypointM ?: Double.MAX_VALUE) <= 200 && !p.offRoute) {
            approachAnnounced = nxt
            val isFinish = nxt == wps.lastIndex
            msg = (if (isFinish) "Finish in 200 metres." else "Waypoint $nxt in 200 metres.").also { speak(it) }
        }
        prefs.edit { putFloat("along", p.alongM.toFloat()); putInt("next", p.nextWaypoint ?: -1) }
        _status.value = _status.value?.copy(progress = p, message = msg)
    }

    private suspend fun load(routeId: Long, forRide: Long, restoreAlong: Double?, restoreNext: Int?) {
        val r = routes.get(routeId) ?: run { clearLocked(); return }
        val geom = PolylineCodec.decode(r.geometry)
        val wps = PolylineCodec.decode(r.waypoints)
        if (geom.size < 2) { clearLocked(); return }
        val nav = RouteNavigator(geom, wps)
        if (restoreAlong != null) nav.restore(restoreAlong, restoreNext)
        navigator = nav; rideId = forRide; lastFixTime = -1; approachAnnounced = -1
        _status.value = GuidanceStatus(r, geom, wps, null, prefs.getBoolean("voice", true), null)
    }

    private fun clearLocked() {
        navigator = null; rideId = null
        prefs.edit { remove("route"); remove("ride"); remove("along"); remove("next") }
        _status.value = null
        tts?.shutdown(); tts = null; ttsReady = false
    }

    // ---------------- alerts ----------------

    private fun spokenDistance(m: Double) = if (m >= 1000) String.format(Locale.US, "%.1f kilometres", m / 1000) else "${(m / 50).toInt() * 50} metres"

    private fun speak(text: String) {
        if (!prefs.getBoolean("voice", true)) return
        val t = tts
        if (t == null) {
            tts = TextToSpeech(context) { st ->
                ttsReady = st == TextToSpeech.SUCCESS
                if (ttsReady) {
                    tts?.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    tts?.speak(text, TextToSpeech.QUEUE_ADD, null, "g${System.nanoTime()}")
                }
            }
        } else if (ttsReady) t.speak(text, TextToSpeech.QUEUE_ADD, null, "g${System.nanoTime()}")
    }

    private fun vibrate(pattern: LongArray) {
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
        runCatching { v?.vibrate(VibrationEffect.createWaveform(pattern, -1)) }
    }
}
