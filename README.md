# Good Intentions

> A friendly nudge, when you need it.

A free Android app for people who open their phone to Google something and find themselves on TikTok 45 minutes later. Good Intentions gently checks in when you've been on a single app longer than you planned — no judgment, no alarm, just a warm shoulder tap.

---

## What it does

- **Detects** which app is in the foreground and how long you've been there
- **Checks in** with a warm, friendly alert when you pass your time threshold
- **Asks** what brought you here and whether you're doing something useful
- **Lets you set intentions** so the alert can remind you what you were actually trying to do
- **Learns your rhythm** and gently suggests adjusting timing if you're consistently continuing past check-ins
- **Sends a quiet summary** when you put the phone down — always framed positively

No ads. Ever. Every feature is currently free; a paid upgrade may come later (see Free vs Pro).

---

## Screenshots

*Coming soon*

---

## Architecture

```
app/src/main/java/com/example/goodintentions/
├── billing/          Google Play In-App Purchases
├── config/           DataStore-based settings & routine models
├── context/          Home detection: geofence, home event log
├── data/             Room database (event log)
├── domain/           Pure logic — resolver, merger, adaptive threshold
├── tracking/         Foreground service, session logic, session summary
└── ui/
    ├── alert/        Check-in screen (the core UX)
    ├── excluded/     Intentional-apps list (Pro)
    ├── main/         Home screen
    ├── onboarding/   First-run flow
    ├── routines/     Routine management (Pro)
    ├── settings/     Settings & billing
    └── stats/        Weekly patterns (Pro)
```

**Stack:** Kotlin · Room · DataStore · Coroutines + Flow · Material Design 3 · Google Play Billing 6.x · MVVM

---

## Free vs Pro

**Right now everything is free.** `PRO_FOR_SALE` in `app/build.gradle.kts` is `false`, which unlocks every feature and hides the upgrade card in Settings. The table below is the planned split if Pro goes on sale.

| Feature | Free | Pro |
|---|---|---|
| Usage tracking + check-ins | ✅ | ✅ |
| Background tracking + boot restart | ✅ | ✅ |
| Intentions list | ✅ | ✅ |
| Adaptive timing suggestions | ✅ | ✅ |
| Session summary notification | ✅ | ✅ |
| Multiple simultaneous routines | ❌ | ✅ |
| Routine inheritance (child routines) | ❌ | ✅ |
| Auto-scheduling by day/time | ❌ | ✅ |
| Intentional apps list | ❌ | ✅ |
| Weekly patterns | ❌ | ✅ |

---

## Setup

### Prerequisites
- Android Studio Hedgehog or later
- JDK 17
- Android SDK 34
- A device or emulator running Android 8.0+ (API 26+)

### Build

```bash
git clone https://github.com/yourusername/good-intentions.git
cd good-intentions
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
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | Only if the user sets up home detection | Save the home point |
| `ACCESS_BACKGROUND_LOCATION` ("Allow all the time") | Only for home detection | Geofence enter/exit while the app is closed |
| `ACTIVITY_RECOGNITION` | Declared | Movement heuristics (optional) |

Location is used only for the optional home geofence. The home point is stored on the device and never leaves it. No analytics, no server.

---

## How check-ins work

1. `UsageTrackingService` (foreground service) ticks every 30 s.
2. It skips the tick if check-ins are paused, snoozed, or a home is set and the user is away.
3. `ActiveRoutineSelector` picks what applies now: routines scheduled for today (inheritance resolved by `RoutineResolver`) and inside their hours (overnight ranges like 23 to 2 wrap). Overlaps use the strictest threshold and combine excluded / on-open apps.
4. `ForegroundAppTracker` folds `UsageEvents` RESUMED/PAUSED into the current foreground app.
5. `UsageSessionEvaluator` decides: on-open prompt, threshold reached, grace-period resume (90 s), resets for the launcher and excluded apps; this app's own screens are ignored.
6. An alert opens `AlertActivity` (own task, light palette) with the app label, routine badge and top intention. Responses feed `ReAlertTracker` for the gentle escalation wording.

Home detection: `HomeLocationManager` saves the home point and registers a 150 m geofence; `GeofenceBroadcastReceiver` flips an at-home flag. Geofences are re-registered at app start and after boot.

---

## Development

### Tests

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\run-tests.ps1            # unit + on-device
powershell -ExecutionPolicy Bypass -File .\scripts\run-tests.ps1 -UnitOnly  # no phone needed
```

The script installs the APKs with `adb install -r` and runs `am instrument`, because Gradle's
`connectedAndroidTest` uninstalls the app afterwards and wipes its data.

| Test | Location | Covers |
|---|---|---|
| `UsageEvaluatorTest` | `src/test/` | Threshold, on-open, grace period, A to B to A, launcher/excluded resets, check-in screen not resetting |
| `ForegroundAppTrackerTest` | `src/test/` | Foreground app from RESUMED/PAUSED events |
| `ActiveRoutineSelectorTest` | `src/test/` | Overnight hours, weekday/weekend, manual, overlaps, inheritance |
| `RoutineResolverTest` | `src/test/` | Inheritance chains, validation, merge |
| `TrackingStatusTest` | `src/test/` | Main-screen status priority |
| `AlertActivityTest` | `src/androidTest/` | Check-in screen content (Espresso, on device) |
| `ActivityEventDaoTest` | `src/androidTest/` | Room DAO (in-memory) |

### Debug-only helpers (never in release builds)

- **Personal routines** (`src/debug/.../dev/DevRoutines.kt`): seed or refresh them with
  `adb shell am broadcast -n com.example.goodintentions.debug/com.example.goodintentions.dev.DevSeedReceiver`
- **Home detection log**: `adb shell run-as com.example.goodintentions.debug cat files/home_events.log`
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
