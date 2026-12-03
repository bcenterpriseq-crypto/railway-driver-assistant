# Railway Driver Assistant 3.0

Android source project for the NRO–ELD / ELD–NRO route.

## Features in this rebuild
- GPS foreground service with persistent notification and Stop action.
- Station proximity alerts for the route stations, with user confirmation before sharing.
- Local arrival history.
- GPS distance and approximate average moving speed.
- Train/SO, locomotive and optional train length (metres).
- Manual ELD departure and return records and monthly ration summary.
- Meal-window reference: breakfast 06:00–08:00, lunch 12:00–14:00, supper 18:00–20:00.
- Translogic II shortcut.
- GitHub Actions workflow to build a debug APK.

## Important limitations
This rebuild is a source project and has not been compiled in this environment. Run the GitHub Actions workflow to verify the Android build before installing.
GPS coordinates are approximate station points, not official railway chainages. Detection can miss or trigger late depending on GPS accuracy, device settings, track alignment and station geography. The app is advisory only, not a signalling, train protection or operating authority system.
Ration entries are personal records only. Meal-window overlaps and payment entitlement must be checked against the current approved Kenya Railways policy / Memo No.224. This app does not calculate an official claim.
The app records manually entered departure/return at ELD. It does not yet automatically infer every away-from-ELD movement or calculate monthly duty hours.
Test stationary and use the phone only when safe and permitted. Never operate it while driving.
