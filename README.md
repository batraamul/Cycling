# Cycling — all-day walking tracker + GPS cycling log for Android

A lightweight native Android app (Kotlin + Jetpack Compose) that:

- **counts your walking steps all day in the background** (screen off, other apps open, after reboot),
- **records activity sessions**: 🚴 Cycling and 🏃 Running / 👟 Jogging (GPS + steps), 🔁 Treadmill (steps × step
  length, no GPS) and 💪 Exercise (time + calories),
- keeps walking and every activity **mutually exclusive**, so the same movement is never counted twice,
- **backs up to your Google Drive** as a JSON file every day, and restores it after a phone reset,
- lets you **calibrate** your step length and GPS distance on a known 1 km course,
- stores everything **only on your phone**, and
- comes in **ten visual themes** (including Army and Air Force) with vector artwork and textures (release APK ≈ 3 MB).

Target device: OnePlus 11R 5G (OxygenOS). Works on any Android 10+ phone.

---

## Install on your phone (no Android Studio needed)

1. On the phone, open the repository's **Releases** page: `https://github.com/batraamul/Cycling/releases`
2. Download the latest `Cycling-vX.Y.Z.apk`.
3. Open the downloaded file. Android will ask to allow installs from your browser/Files app
   (**Settings › Install unknown apps**) — allow it for that app only.
4. Tap **Install**, then **Open**.
5. Complete onboarding: height/weight → permissions → battery settings → **Start tracking**.

**Updating to a newer version:** download the newer `Cycling-vX.Y.Z.apk` and open it — Android shows **Update**
instead of Install. Your data is kept *as long as both APKs are signed with the same release key* (all official
releases are) and the version number is higher. **Never uninstall to "update"** — uninstalling deletes your history.
The app has no internet access, so it cannot update itself; check the Releases page for new versions.

**Debug builds** (from the Actions tab) have the package name `com.batraamul.cycling.debug` and install *alongside*
the release app as a separate test app with its own data.

### Install from a computer with ADB (optional)
```bash
adb devices                                   # phone must show as "device" (enable USB debugging first)
adb install -r Cycling-v1.0.0.apk             # -r = replace/update, keeps data
```

---

## Using the app

| Screen | What it does |
|---|---|
| **Today** | Steps vs goal, walking/cycling km, calories (estimate), tracking status, **Start Cycling** |
| **Ride** | Live distance, time, speed, GPS accuracy, route; Pause/Resume, Finish Cycling, Discard |
| **Calibration Centre** | Step length (single-step, course, manual; walking & running) and 1 km GPS calibration |
| **Analysis** | Weekly bar charts and totals, all-time totals |
| **Activities** | History of all sessions (paged) with type, route (GPS types), steps, pace and raw vs corrected distance |
| **Settings** | 10 themes, walking on/off, **Google Drive backup & restore**, step-sensor choice, profile, permissions, battery guide |

### Tracking modes
- **Default: Walking ON.** Status shows *Walking Tracking Active*. No GPS is used for walking.
- **Start Cycling** → walking total is saved, the step sensor is stopped, GPS starts.
  Status: *Cycling Active — Walking Paused*.
- **Pause** keeps the ride open and does **not** restart step counting.
- **Finish Cycling** → ride saved → walking resumes automatically.
- **Discard** (with confirmation) deletes only that ride.

Steps you take while a ride is active (e.g. pushing the bike) are intentionally **not** counted.

### Activity types
| Activity | Uses | Distance from |
|---|---|---|
| Cycling | GPS | GPS × your cycling calibration |
| Running, Jogging | GPS + step sensor | GPS; steps and cadence recorded too |
| Treadmill | step sensor (no GPS) | steps × step length — calibrate a *running* step length for accuracy |
| Exercise (gym, yoga…) | timer only | — (calories estimated at MET 5) |

Steps from running, jogging and treadmill sessions count towards your daily step total (once).

### Backup to Google Drive
**Settings › Backup & restore › Set up Google Drive backup** → in the file picker tap ☰ › **Drive**, pick a folder,
**Save**. The app then refreshes that file every day and a few minutes after each activity. The Google Drive app
uploads it — this app itself still has **no internet permission** and needs no Google sign-in.

**After a factory reset / on a new phone:** install the APK → on the first onboarding screen tap **Restore from a
backup file** → choose `Cycling-backup.json` in Drive → check the summary → **Restore**. Restore *merges*: nothing
on the phone is deleted and restoring twice changes nothing. Then set up the backup file again (Android forgets
the file permission after a reset).

### Analysis (v1.3.0)
Day / Week / Month views with activity rings (steps, active minutes, distance against daily goals), comparison with
the previous period, a 24-hour timeline of the day's sessions, steps-per-day bars with the goal line, stacked
walking/cycling/running distance, a month **step calendar** (heat-map, gold ring = goal reached), a 7-day trend
line, a 🔥 goal streak, personal bests and milestone badges. Each activity's detail page has a **speed-coloured
route on the map**, a speed-along-the-ride chart and kilometre splits.

### Maps, route planning and guidance (v1.3.0)
- **Satellite map** (Esri World Imagery with road and place names) or **Street map** (OpenStreetMap) — switch at the
  top right of any map. No account or API key.
- **Routes tab › Plan a new route:** tap the map to drop waypoints; the route follows bicycle roads or foot paths
  (OSRM routing on routing.openstreetmap.de), or straight lines. *Loop* returns to the start; *Save* names it.
- **Ride** a saved route as cycling, running or jogging: the ride screen shows the blue planned line, your orange
  track and position, distance to the next waypoint and to the finish. It buzzes and speaks (offline text-to-speech)
  200 m before a waypoint, at each waypoint, when you leave the route (> 50 m for 3 fixes) and on arrival.

### Auto-pause (v1.3.0)
For GPS activities the main timer is **moving time**: when you stop (traffic light, break), the timer freezes
within about 5 seconds and the screen and notification show *Auto-paused*; it restarts by itself when you ride
off. Total time including stops is still recorded and shown in the activity details. Average speed, calories and
analysis use moving time.

### Pause step counting (motorbike, car, bus)
Engine vibration and road bumps can be miscounted as steps. On the Today screen tap **Pause step counting** and
choose 30 min, 1 h, 2 h or *until I resume* — or use **Pause steps 1 h** in the notification. Timed pauses resume
automatically; **Resume** is available on the Today screen and in the notification. Use **Start Cycling** for a
bicycle ride instead (it pauses steps *and* records the ride).

### OnePlus / OxygenOS battery settings
OxygenOS may stop background apps. In onboarding (or Settings) tap **Allow unrestricted battery**, and in
*App settings › Battery usage* enable **Allow background activity**. Optionally lock the app in Recent apps.

---

## Build it yourself

Requirements: JDK 17+, Android SDK (platform 36, build-tools 36). Android Studio is optional.

```bash
git clone https://github.com/batraamul/Cycling.git && cd Cycling
echo "sdk.dir=$HOME/Android/Sdk" > local.properties        # path to your Android SDK
./gradlew testDebugUnitTest      # 74 unit, integration, migration and backup tests
./gradlew lintDebug              # static checks
./gradlew assembleDebug          # → app/build/outputs/apk/debug/app-debug.apk
```

Signed release (needs your keystore — see [docs/SIGNING.md](docs/SIGNING.md)):
```bash
./gradlew assembleRelease        # → app/build/outputs/apk/release/app-release.apk
```

### CI/CD
- **Android CI** (`.github/workflows/android-ci.yml`): every push/PR runs tests, lint and builds the debug APK (artifact).
- **Release** (`.github/workflows/release.yml`): pushing a tag `vX.Y.Z` builds a signed APK and publishes a GitHub Release.
  Needs the four signing secrets described in [docs/SIGNING.md](docs/SIGNING.md).

### Project layout
```
app/src/main/java/com/batraamul/cycling/
  core/       pure Kotlin logic (step detector, GPS filter, state machine, calibration maths,
              route maths: polyline codec, route navigator, splits, streaks/badges) — unit-tested
  data/       Room database: entities, DAOs, repository
  tracking/   TrackingEngine (mode controller), foreground service, sensors, boot receiver
  ui/         Compose screens, 10 themes, shared components, charts (components/Charts.kt), maps (map/OsmMap.kt)
app/src/test/ unit tests (core/) and Robolectric integration tests (integration/)
docs/         architecture, testing plan, signing, release notes
```
See **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)** for how it all works and **[docs/TESTING.md](docs/TESTING.md)**
for the on-phone acceptance test and battery test plan.

## Privacy
No accounts and no analytics. Since v1.3.0 the app has the INTERNET permission, used for two things only:
downloading map pictures while a map is on screen (from Esri and OpenStreetMap — they see which map area is
viewed, as any map website would) and sending the **waypoints you tap** to the routing server when planning a route.
Your recorded activities, steps and location history are never uploaded. Data is excluded from Android's automatic
cloud backup; your own JSON backup goes only to the file you choose.

Map data © OpenStreetMap contributors (ODbL). Satellite imagery © Esri, Maxar, Earthstar Geographics.
Routing: OSRM on FOSSGIS servers (routing.openstreetmap.de), fair-use policy.

## Screenshots (rendered by the opt-in screenshot test)
| Army | Air Force | Midnight Neon |
|---|---|---|
| ![Army](docs/screenshots/army.jpg) | ![Air Force](docs/screenshots/air-force.jpg) | ![Midnight Neon](docs/screenshots/midnight-neon.jpg) |

| Week analysis | Month analysis | Activity detail | Guided ride | Route planner |
|---|---|---|---|---|
| ![](docs/screenshots/analysis-week.jpg) | ![](docs/screenshots/analysis-month.jpg) | ![](docs/screenshots/ride-detail.jpg) | ![](docs/screenshots/ride-guided.jpg) | ![](docs/screenshots/route-planner.jpg) |
