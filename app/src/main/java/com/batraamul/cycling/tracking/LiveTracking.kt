package com.batraamul.cycling.tracking

import com.batraamul.cycling.core.ActivityType
import com.batraamul.cycling.core.GpsFix
import com.batraamul.cycling.core.ModeState

enum class TrackingIssue {
    ACTIVITY_PERMISSION_MISSING,
    NO_STEP_SENSOR,
    LOCATION_PERMISSION_MISSING,
    GPS_DISABLED,
    RIDE_INTERRUPTED,
}

data class LiveRide(
    val rideId: Long,
    val isCalibration: Boolean,
    val rawDistanceM: Double,
    val factor: Double,
    val elapsedMs: Long,
    val activeSinceMs: Long?,
    val movingMs: Long,
    val speedMps: Double?,
    val accuracyM: Float?,
    val fixCount: Int,
    val meanAccuracyM: Double?,
    val route: List<GpsFix>,
    val type: ActivityType = ActivityType.CYCLING,
    val steps: Long = 0,
    /** Wall-clock time [movingMs] was last advanced while moving; null when stopped (auto-paused). */
    val movingAsOfMs: Long? = null,
    /** Latest GPS position (accepted or held), for the live map and navigation. */
    val position: GpsFix? = null,
) {
    val correctedDistanceM: Double get() = rawDistanceM * factor
    fun elapsedAt(nowMs: Long): Long = elapsedMs + (activeSinceMs?.let { (nowMs - it).coerceAtLeast(0) } ?: 0)

    /**
     * Moving time ticking smoothly between GPS fixes. It only advances while the last fix said
     * "moving", and never more than [AUTO_PAUSE_AFTER_MS] past that fix, so the timer freezes on
     * its own when you stop (auto-pause) and starts again when you ride off.
     */
    fun movingAt(nowMs: Long): Long = movingMs + (movingAsOfMs?.let { (nowMs - it).coerceIn(0, AUTO_PAUSE_AFTER_MS) } ?: 0)

    /** True when a GPS session is running but you have stopped (or GPS has gone quiet). */
    fun autoPausedAt(nowMs: Long): Boolean = type.usesGps && fixCount > 0 &&
        (movingAsOfMs == null || nowMs - movingAsOfMs > AUTO_PAUSE_AFTER_MS)

    /** The time to show as "the" session time: moving time for GPS activities, clock time for the rest. */
    fun displayTimeAt(nowMs: Long): Long = if (type.usesGps) movingAt(nowMs) else elapsedAt(nowMs)

    companion object { const val AUTO_PAUSE_AFTER_MS = 5_000L }
}

/** Live, in-memory view of the tracker (not yet saved values included), observed by the UI. */
data class LiveStatus(
    val engineRunning: Boolean = false,
    val mode: ModeState = ModeState(),
    val stepSource: StepSourceKind? = null,
    /** Steps detected but not yet written to the database (written in batches to save battery). */
    val pendingSteps: Long = 0,
    val issues: Set<TrackingIssue> = emptySet(),
    val ride: LiveRide? = null,
)
