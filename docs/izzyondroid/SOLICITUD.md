# IzzyOnDroid Submission Reference (Upstream StradaOS)

> Note: This document is preserved from upstream [StradaOS](https://github.com/lordnordic-debug/StradaOS) as a reference for IzzyOnDroid submission details.

Where: https://codeberg.org/IzzyOnDroid/repodata/issues → **New issue** → App request template.
Requirement: a free Codeberg account.

---

**Title:** `[AppRequest] Strada-Reloaded`

**Repository URL:** https://github.com/nothanks91/Strada-Reloaded

**License:** GPL-3.0-only

**Package name:** `com.stradaos.launcher`

**Checklist:**
- [x] The app complies with the App Inclusion Policy.
- [x] The app is not already listed in the repo or issue tracker.
- [x] The Fastlane folder is available in the app's repo.
- [x] I am the developer of this app.

**Description / additional info:**

```
Strada-Reloaded is a free, open-source home screen (launcher) for Android car head units,
based on StradaOS (https://github.com/lordnordic-debug/StradaOS).
It targets affordable head units that claim "Android 6+" but actually run Android 4.x
(minSdk 16), where Play Store no longer works, and it also runs on modern units.
Features: live & offline OpenStreetMap maps, built-in turn-by-turn navigation (Photon,
Nominatim, OSRM, offline .map search & A* routing, TextToSpeech voice guidance), optional
live traffic overlay & traffic-aware routing (TomTom API key or custom tile URL),
speedometer (GPS), weather (Open-Meteo), now-playing card with cover art for Bluetooth
and Android Auto (Open Headunit), Android Auto / CarPlay buttons, light/dark themes,
and factory shortcuts (radio, reverse camera…).

- Plain Java, no third-party SDKs, no trackers, no ads. APK under 1 MB.
- Fastlane metadata (en-US, es-ES) is in fastlane/metadata/android.

Permissions:
- INTERNET, ACCESS_NETWORK_STATE: map tiles, search, routing, optional traffic tiles, weather, optional update check.
- ACCESS_FINE/COARSE_LOCATION: map position, turn-by-turn navigation, speedometer, local weather.
- READ_EXTERNAL_STORAGE / WRITE_EXTERNAL_STORAGE (maxSdk 28) / READ_MEDIA_IMAGES:
  vehicle photo selection, settings backup/restore, offline .map files, diagnostics export.
- BLUETOOTH: show Bluetooth music state on the home screen.
- KILL_BACKGROUND_PROCESSES: optional — stops factory mirroring apps (e.g. EasyConnection)
  that lock the USB port when another connection app (e.g. Open Headunit) is selected.
- GET_TASKS / REORDER_TASKS: on Android 4.x head units, detect active factory audio source
  and return to the previous app after switching audio source.
- REQUEST_INSTALL_PACKAGES: install Open Headunit from USB on units without a store,
  and opt-in GitHub updater.
- AccessibilityService (opt-in): reads Open Headunit notification for Android Auto cover art
  on Android 4.x where NotificationListenerService does not exist.
- NotificationListenerService (opt-in, Android 5+): now-playing info from music apps.

Network services: OpenStreetMap / OpenTopoMap / Esri (fallback), Photon, Nominatim, OSRM,
optional TomTom (routing & traffic tiles), Open-Meteo, BigDataCloud (city fallback),
download.mapsforge.org (offline maps), and GitHub (opt-in updates).
```
