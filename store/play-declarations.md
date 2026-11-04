# Play Console declarations (draft answers)

Play Console asks for most of these under **Policy and programs > App content** once a bundle is uploaded. Background location and the special-use foreground service also need a short demo video (screen recording is fine).

## Sensitive permissions

**Background location (ACCESS_BACKGROUND_LOCATION)**
- Feature: Routines can be limited to a saved place (for example Home or the gym). Android geofencing tells the app when the user arrives at or leaves that place, so the right check-in timing applies even when the app is closed.
- Why background access is needed: arrivals and departures happen while the app isn't open; without it, place-based routines can't start or stop.
- Disclosure: onboarding step 3 ("Places, optional") explains this before the system prompt, and the feature is optional.
- Video: show adding a place in Settings > Places, assigning it to a routine, and the routine turning on after arriving.

**Foreground service, special use (FOREGROUND_SERVICE_SPECIAL_USE)**
- Use: watches which app is in the foreground (via Usage Access) during the user's active routines, so a check-in can appear after the time they chose. It shows an ongoing notification with the active routine.
- Why no standard type fits: the service isn't media, location, data sync, or health; it's a user-started digital-wellbeing timer.
- Video: turn on the background check-in assistant in Settings, open a tracked app, and the check-in appears.

**Usage access (PACKAGE_USAGE_STATS)**
- No Play form, but Play requires a prominent disclosure. Onboarding step 2 explains what Usage Access shows and why before opening system settings.

**Display over other apps (SYSTEM_ALERT_WINDOW)**
- Used only to show the check-in on top of the app the user is in.

**Physical activity (ACTIVITY_RECOGNITION)**
- Used to tell walking from still, to adjust check-ins; on-device only.

## Data safety
- Data collected: **None.** Nothing leaves the device; Play counts only data transmitted off the device.
- Data shared: **None.**
- Notes for later review: voice input text comes from the system speech service, and Gemini sends task titles to the app (on-device). Neither is the app transmitting data; revisit if that changes.
- Encrypted in transit / deletion request: not applicable (no collection). Users delete data by clearing storage or uninstalling.

## Other App content items
- **Privacy policy:** https://alexanderbowers.github.io/Good-Intentions/privacy.html
- **Ads:** No ads.
- **App access:** All features available without login (no special instructions; note that check-ins require granting Usage Access).
- **Content rating:** questionnaire answers are all "No" (no violence, user content, gambling, etc.), which typically gives Everyone / PEGI 3.
- **Target audience:** 18+ (avoids the Families policy; the app isn't for children).
- **Health apps declaration:** the listing mentions ADHD. If asked, select that it is not a health or medical app; it's a productivity tool and the listing says it isn't a medical device.
- **Financial features / government / news:** none.
