# Good Intentions

> A friendly nudge, when you need it.

A free Android app for people who open their phone to Google something and find themselves on TikTok 45 minutes later. Good Intentions gently checks in when you've been on your phone longer than you planned, even if you've been hopping between apps — no judgment, no alarm, just a warm shoulder tap.

---

## What it does

- **Keeps your intentions in one list.** The home screen is your task list; the top item is what check-ins remind you of.
- **Checks in** with a warm, single acknowledgement when you've been on your phone longer than you planned. You decide whether to stop or keep going; the app just taps your shoulder.
- **Runs on routines.** A routine can have days and hours, a place, both, or neither (then it's always on). Overlapping routines use the strictest timing.
- **Knows your places.** Draw a place's perimeter on a map; routines start and stop as you arrive and leave, and can show or ask for notes when you do.
- **Extra check-ins** a routine can add: a daily time limit, lots of pickups in a short window, or set times of day.
- **Adds intentions from anywhere:** Gemini ("add dishes, walking the dogs, and returning a package"), a Quick Settings tile, the share sheet, an app shortcut, or the home screen widget.
- **Learns your rhythm** and counts how many check-ins a task takes before it's done.
- **Sends a quiet summary** when you put the phone down, always framed positively.
- **Backs up** routines, places, the task list and allowed apps to a file you can restore.

No ads, no accounts, no analytics. Everything stays on the phone.

---

## Screenshots

| Check-in | Focus | Quick add | Routines | Onboarding |
|---|---|---|---|---|
| ![Check-in](store/screenshot-checkin.png) | ![Focus](store/screenshot-focus.png) | ![Quick add](store/screenshot-quickadd.png) | ![Routines](store/screenshot-routines.png) | ![Onboarding](store/screenshot-onboarding.png) |

---

## Architecture

```
app/src/main/java/com/example/goodintentions/
├── appfunctions/     Gemini app function: add one or several intentions by voice
├── billing/          Google Play Billing (Pro upgrade)
├── config/           DataStore settings, routines, places, backup
├── context/          Places: geofences, arrive/leave handling, routine alarms
├── data/             Room database (check-in and activity history)
├── domain/           Pure logic: routine selection and inheritance, place and time automations, stats
├── tracking/         Foreground service, session evaluation, extra check-ins, session summary
├── utils/            Permissions, window insets
└── ui/
    ├── alert/        Check-in screen (the core UX)
    ├── excluded/     Allowed apps (Pro)
    ├── intentions/   Task list (home screen)
    ├── main/         Main activity and status
    ├── nav/          Bottom navigation
    ├── notes/        Routine notes
    ├── onboarding/   First-run flow
    ├── places/       Places list and map perimeter editor
    ├── routines/     Routine list and editor
    ├── settings/     Settings, appearance, backup, billing
    ├── stats/        Patterns and check-ins per task
    ├── theme/        Palettes and fonts
    └── widget/       Home screen widget
```

The source package is `com.example.goodintentions`; the published application ID is `com.cloudydaygames.goodintentions` (`.debug` for debug builds).

**Stack:** Kotlin · Room · DataStore · Coroutines + Flow · Material Design 3 · Google Play Billing · Google Maps SDK · AndroidX App Functions · MVVM

---

## Free vs Pro

**Right now everything is free.** `PRO_FOR_SALE` in `app/build.gradle.kts` is `false`, which unlocks every feature and hides the upgrade card in Settings.

When Pro goes on sale ($0.99, one-time), the only feature it locks today is **allowed apps** (apps that never trigger a check-in, globally or per routine). Everything else stays free.

---

## Setup

### Prerequisites
- A recent Android Studio
- JDK 17
- Android SDK 37 (compile), targets 36
- A device or emulator running Android 8.0+ (API 26+)

### Build

```bash
git clone https://github.com/AlexanderBowers/Good-Intentions.git
cd Good-Intentions
./gradlew assembleDebug
```

### Required setup steps

1. **Usage Access permission** — the app will prompt the user to grant this in Settings > Special app access > Usage access. It cannot be granted programmatically; the user must do it manually.

2. **Google Play Billing** (only once `PRO_FOR_SALE` is `true`) — requires the app to be uploaded to the Play Console as at least an internal testing track. Billing will not work in a local debug build against a live product ID without this step. See the [Play Billing setup guide](https://developer.android.com/google/play/billing/getting-ready).

3. **In-app product** — create a one-time product in Play Console with ID `good_intentions_pro` and price $0.99.

4. **Google Maps key** (for drawing places on a map) — in Google Cloud Console, enable *Maps SDK for Android* on a project with billing turned on, create an API key, and restrict it to Android apps. Add one entry per package name and signing certificate SHA-1:
   - `com.cloudydaygames.goodintentions` with the **upload key** SHA-1 (sideloaded release builds)
   - `com.cloudydaygames.goodintentions` with the **Play app signing key** SHA-1 (builds installed from Google Play; find it in Play Console > Test and release > App integrity)
   - `com.cloudydaygames.goodintentions.debug` with the **debug key** SHA-1

   `./gradlew signingReport` prints the debug and upload SHA-1s. Under *API restrictions*, limit the key to *Maps SDK for Android*. Then add it to `local.properties`, which is never committed:

   ```properties
   MAPS_API_KEY=your-key-here
   ```

   Without a key everything else works; the place map shows a "not set up" message.

### Permissions

| Permission | When requested | Purpose |
|---|---|---|
| `PACKAGE_USAGE_STATS` | Onboarding (manual, in system settings) | Know which app is in the foreground |
| `SYSTEM_ALERT_WINDOW` ("Display over other apps") | Main-screen banner / Settings | Android 10+ blocks a background service from showing the check-in screen without it |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` | Declared, no dialog | The tracking service (type `specialUse`) |
| `POST_NOTIFICATIONS` | Optional | The service's ongoing notification |
| `RECEIVE_BOOT_COMPLETED` | Declared, no dialog | Restart tracking after a reboot or app update |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | Only if the user adds a place | Save the place and show it on the map |
| `ACCESS_BACKGROUND_LOCATION` ("Allow all the time") | Only for places | Geofence arrive/leave while the app is closed |
| `ACTIVITY_RECOGNITION` | Declared | Movement heuristics (optional) |
| `INTERNET` | Declared, no dialog | Google Maps tiles for the place editor |
| `BIND_QUICK_SETTINGS_TILE` / `BIND_APP_FUNCTION_SERVICE` | Declared, no dialog | Quick-add tile and the Gemini app function |

Location is used only for optional places. Places are stored on the device and never leave it. No analytics, no server.

---

## How check-ins work

1. `UsageTrackingService` (foreground service) ticks every 30 s.
2. It skips the tick if check-ins are paused or snoozed, or no routine is active. There are no check-ins without active tasks.
3. `ActiveRoutineSelector` picks what applies now: routines scheduled for today (inheritance resolved by `RoutineResolver`), inside their hours (overnight ranges like 23 to 2 wrap) and at their place if they have one. Overlaps use the strictest threshold and combine allowed / on-open apps.
4. `ForegroundAppTracker` folds `UsageEvents` RESUMED/PAUSED into the current foreground app.
5. `UsageSessionEvaluator` decides: on-open prompt, threshold reached, grace-period resume (90 s), resets for the launcher and allowed apps; this app's own screens are ignored. `ExtraCheckIns` adds the daily-limit, pickup and set-time check-ins.
6. A check-in opens `AlertActivity` (own task) with the app label, routine and top intention. Any response, including Home or the app switcher, counts as acknowledging it; what's tracked is how many check-ins a task needs before it's done.

Places: `PlaceManager` registers a geofence per place; `GeofenceBroadcastReceiver` and `PlaceVisitHandler` handle arrive/leave (routine on/off, notes). Geofences are re-registered at app start and after boot.

---

## Development

### Tests

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\run-tests.ps1            # unit + on-device
powershell -ExecutionPolicy Bypass -File .\scripts\run-tests.ps1 -UnitOnly  # no phone needed
```

The script installs the APKs with `adb install -r` and runs `am instrument`, because Gradle's
`connectedAndroidTest` uninstalls the app afterwards and wipes its data.

Unit tests (`src/test/`, no phone needed) cover the pure logic: `UsageEvaluatorTest`, `ForegroundAppTrackerTest`, `ExtraCheckInsTest`, `ActiveRoutineSelectorTest`, `RoutineResolverTest`, `RoutineDefaultsTest`, `RoutineTimeAutomationTest`, `PlaceAutomationTest`, `GeoCircleTest`, `TrackingStatusTest`, `TaskStatsTest`, `RhythmInsightTest`, `IntentionBatchTest`, `FormEntriesTest` and `BackupTest`.

On-device tests (`src/androidTest/`): `AlertActivityTest` (check-in screen, Espresso), `ActivityEventDaoTest` (Room DAO, in-memory) and `MigrationTest` (database migrations).

### Debug-only helpers (never in release builds)

- **Personal routines** (`src/debug/.../dev/DevRoutines.kt`): seed or refresh them with
  `adb shell am broadcast -n com.cloudydaygames.goodintentions.debug/com.example.goodintentions.dev.DevSeedReceiver`
- **Places log**: `adb shell run-as com.cloudydaygames.goodintentions.debug cat files/home_events.log`
- **Emulator**: usage access is pre-granted there, so `PermissionManager.devUsageGranted` simulates a fresh install (emulator only).

---

## Contributing

The source is public so you can read it, report bugs, and suggest fixes, but it is **not open source**. Pull requests are welcome for bug fixes. Please open an issue before working on a new feature. By submitting a pull request, you agree to the contribution terms in the [LICENSE](LICENSE).

You may not copy, redistribute, or publish this app or its code, or a modified version of it, in any form.

---

## Design principles

- **Zero judgment.** The user downloaded this app because they want to improve. The app is on their side.
- **Warm, not clinical.** No red colors, no alarm sounds, no words like "failed" or "exceeded."
- **Genuinely useful free tier.** The core loop works without paying. Pro adds depth, not access.
- **Privacy first.** All data stays on device. No analytics, no tracking, no server.

---

## License

Copyright (c) 2025-2026 Alexander Bowers (Cloudy Day Games). All rights reserved.

Proprietary. The source is visible for review only. See [LICENSE](LICENSE) for what is and isn't permitted. "Good Intentions" and the app icon are trademarks and are not licensed for reuse.
