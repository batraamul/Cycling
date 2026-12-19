package com.batraamul.cycling.ui

import android.graphics.Bitmap
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import android.graphics.Canvas
import androidx.compose.foundation.background
import androidx.test.core.app.ApplicationProvider
import com.batraamul.cycling.CyclingApp
import com.batraamul.cycling.data.DailyActivity
import com.batraamul.cycling.ui.theme.AppThemes
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * Renders the real Today and Settings screens in every theme to PNG files, so the look can be
 * reviewed without a phone. Opt-in (slow): ./gradlew testDebugUnitTest -Pscreenshots --tests '*ScreenshotTest*'
 * Output: app/build/screenshots/. Robolectric's native graphics draws with the same Skia engine as Android.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")   // roughly a OnePlus 11R in portrait
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun renderEveryTheme() = runBlocking {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir") ?: "build/screenshots").apply { mkdirs() }
        val app = ApplicationProvider.getApplicationContext<CyclingApp>()
        val db = app.container.db
        db.settings().save(db.settings().getOrDefault().copy(onboardingDone = true, themeId = 0))
        db.tracking().saveDay(DailyActivity(LocalDate.now().toString(), 6240, 4400.0, 1))
        val vm = AppViewModel(app)
        compose.setContent { CyclingAppUi(vm) }
        for (t in AppThemes) {
            db.settings().save(db.settings().getOrDefault().copy(themeId = t.id))
            awaitTrue { vm.settings.value?.themeId == t.id }
            compose.waitForIdle()
            save(dir, "today-${t.id}-${t.name.replace(' ', '_')}")
        }
    }

    /**
     * Analysis (day / week / month) and an activity's detail screen, rendered on a very tall "phone" so
     * the whole scrolling page fits in one image. 40 days of made-up but realistic history.
     */
    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h2400dp-xhdpi")
    fun renderAnalysisAndDetail() = runBlocking {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir") ?: "build/screenshots").apply { mkdirs() }
        val app = ApplicationProvider.getApplicationContext<CyclingApp>()
        val db = app.container.db
        db.settings().save(db.settings().getOrDefault().copy(onboardingDone = true, themeId = 9, dailyStepGoal = 7000))
        val today = LocalDate.now()
        val zone = java.time.ZoneId.systemDefault()
        var rideId = 0L
        for (k in 0..40) {
            val d = today.minusDays(k.toLong())
            val steps = (4200 + (k * 2731) % 7400).toLong()
            db.tracking().saveDay(DailyActivity(d.toString(), steps, steps * 0.7055, 1))
            if (k % 3 == 0) {
                val start = d.atTime(7, 10 + k % 30).atZone(zone).toInstant().toEpochMilli()
                val dist = 8000.0 + (k * 937) % 9000
                val moving = (dist / 5.2 * 1000).toLong()
                val id = db.tracking().insertRide(com.batraamul.cycling.data.Ride(day = d.toString(), startTimeMs = start, endTimeMs = start + moving + 300_000,
                    status = "COMPLETED", rawDistanceM = dist, elapsedMs = moving + 300_000, movingMs = moving, topSpeedMps = 9.5, fixCount = 900, kcal = dist / 30))
                if (k == 0) rideId = id
            }
            if (k % 4 == 1) {
                val start = d.atTime(18, 5).atZone(zone).toInstant().toEpochMilli()
                db.tracking().insertRide(com.batraamul.cycling.data.Ride(day = d.toString(), startTimeMs = start, endTimeMs = start + 1_800_000,
                    status = "COMPLETED", rawDistanceM = 4200.0, elapsedMs = 1_800_000, movingMs = 1_750_000, activityType = "RUNNING", steps = 4900, kcal = 300.0))
            }
        }
        // A 12 km loop around central Delhi with varying speed for the detail screen.
        val pts = (0..720).map { i ->
            val a = i / 720.0 * 2 * Math.PI
            val v = 4.0 + 3.0 * Math.sin(a * 3)
            com.batraamul.cycling.data.RoutePoint(rideId = rideId, timeMs = i * 2400L, lat = 28.6129 + 0.017 * Math.sin(a), lon = 77.2295 + 0.02 * (1 - Math.cos(a)),
                accuracyM = 4f, speedMps = v.toFloat(), segment = 0)
        }
        db.tracking().insertPoints(pts)
        val vm = AppViewModel(app)
        val screen = androidx.compose.runtime.mutableIntStateOf(0)
        compose.setContent { com.batraamul.cycling.ui.theme.CyclingTheme(themeId = 9) {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(androidx.compose.material3.MaterialTheme.colorScheme.background)) {
                androidx.compose.runtime.key(screen.intValue) {
                    if (screen.intValue < 3) com.batraamul.cycling.ui.screens.AnalyticsScreen(vm, initialSpan = screen.intValue)
                    else com.batraamul.cycling.ui.screens.RideDetailScreen(vm, rideId) {}
                } } } }
        for ((i, name) in listOf("analysis-day", "analysis-week", "analysis-month", "ride-detail").withIndex()) {
            screen.intValue = i
            awaitTrue { compose.onAllNodesWithText("Loading…").fetchSemanticsNodes().isEmpty() &&
                (i < 3 || compose.onAllNodesWithText("Kilometre splits", substring = true).fetchSemanticsNodes().isNotEmpty()) }
            repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(40) }
            compose.mainClock.advanceTimeBy(2000)
            compose.waitForIdle()
            save(dir, name)
        }
    }

    /** Routes list, the planner with a saved road-snapped route, the Today screen, and a live ride following the route. */
    @Test
    @Config(sdk = [35], qualifiers = "w411dp-h1500dp-xhdpi")
    fun renderRoutesAndGuidedRide() = runBlocking {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir") ?: "build/screenshots").apply { mkdirs() }
        val app = ApplicationProvider.getApplicationContext<CyclingApp>()
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION,
            android.Manifest.permission.ACTIVITY_RECOGNITION)
        shadowOf(app.getSystemService(android.location.LocationManager::class.java)).setProviderEnabled(android.location.LocationManager.GPS_PROVIDER, true)
        val c = app.container
        c.db.settings().save(c.db.settings().getOrDefault().copy(onboardingDone = true, themeId = 9, dailyStepGoal = 7000))
        val today = LocalDate.now()
        for (k in 0..10) c.db.tracking().saveDay(DailyActivity(today.minusDays(k.toLong()).toString(), (5000 + k * 913L % 4000), 3500.0, 1))
        val osrm = com.batraamul.cycling.data.OsrmRouter.parse(javaClass.classLoader!!.getResource("osrm-bike-delhi.json").readText())
        val wps = listOf(osrm.geometry.first(), osrm.geometry[osrm.geometry.size / 2], osrm.geometry.last())
        val routeId = c.db.routes().insert(com.batraamul.cycling.data.PlannedRoute(name = "India Gate morning loop", createdAtMs = 1, updatedAtMs = 1,
            profile = "bike", waypoints = com.batraamul.cycling.core.PolylineCodec.encode(wps),
            geometry = com.batraamul.cycling.core.PolylineCodec.encode(osrm.geometry), distanceM = osrm.distanceM))
        val vm = AppViewModel(app)
        val screen = androidx.compose.runtime.mutableIntStateOf(0)
        compose.setContent { com.batraamul.cycling.ui.theme.CyclingTheme(themeId = 9) {
            val nav = androidx.navigation.compose.rememberNavController()
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(androidx.compose.material3.MaterialTheme.colorScheme.background)) {
                androidx.compose.runtime.key(screen.intValue) {
                    when (screen.intValue) {
                        0 -> com.batraamul.cycling.ui.screens.RoutesScreen(vm, {}, {})
                        1 -> com.batraamul.cycling.ui.screens.RoutePlannerScreen(vm, routeId) {}
                        2 -> com.batraamul.cycling.ui.screens.HomeScreen(vm, nav)
                        else -> com.batraamul.cycling.ui.screens.RideScreen(vm, nav)
                    }
                } } } }
        for ((i, name) in listOf("routes", "planner", "today-week").withIndex()) {
            screen.intValue = i
            awaitTrue { compose.onAllNodesWithText(if (i == 2) "streak" else "India Gate", substring = true).fetchSemanticsNodes().isNotEmpty() || i == 1 }
            repeat(60) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(50) }
            compose.mainClock.advanceTimeBy(2000); compose.waitForIdle()
            save(dir, name)
        }
        // Live ride along the planned route, 60 % of the way, slightly off the line at the end.
        val e = c.engine
        e.restore(true)
        val start = e.startSession(com.batraamul.cycling.core.ActivityType.CYCLING) as com.batraamul.cycling.tracking.CommandResult.Ok
        c.guidance.start(routeId, start.rideId!!)
        val g = osrm.geometry
        var t = System.currentTimeMillis() - 600_000
        for (k in 0 until (g.size * 0.6).toInt()) {
            t += 3000
            e.injectFix(com.batraamul.cycling.core.GpsFix(t, g[k].lat, g[k].lon, 4f, 5.5f))
        }
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(50) }
        screen.intValue = 3
        awaitTrue { compose.onAllNodesWithText("Following:", substring = true).fetchSemanticsNodes().isNotEmpty() }
        repeat(60) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(50) }
        compose.mainClock.advanceTimeBy(2000); compose.waitForIdle()
        save(dir, "ride-guided")
    }

    /** Lets the main thread and Room's background threads run until [cond] holds (Robolectric's main looper is paused). */
    private fun awaitTrue(cond: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(50)
        }
        error("condition not reached")
    }

    private fun save(dir: File, name: String) {
        val view = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
