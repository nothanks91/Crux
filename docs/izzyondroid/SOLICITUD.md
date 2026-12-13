# IzzyOnDroid Submission Reference

Where: https://codeberg.org/IzzyOnDroid/repodata/issues → **New issue** → App request template.
Requirement: a free Codeberg account.

---

**Title:** `[AppRequest] Crux`

**Repository URL:** https://github.com/nothanks91/Crux

**License:** GPL-3.0-only

**Package name:** `com.crux.launcher`

**Checklist:**
- [x] The app complies with the App Inclusion Policy.
- [x] The app is not already listed in the repo or issue tracker.
- [x] The Fastlane folder is available in the app's repo (`fastlane/metadata/android/`).
- [x] I am the developer/maintainer of this app.

**Description / additional info:**

```
Crux is a free, ad-free, open-source home screen launcher for Android car head units
(Android 4.1+ / minSdk 16 up to Android 17), based on StradaOS (GPL-3.0) by lordnordic-debug.
It installs like a regular app with no root or flashing required, reviving older "Android 6+"
head units (which often run Android 4.x where Play Store no longer works) while also running
smoothly on modern hardware.

Features:
- Built-in turn-by-turn navigation: offline .map rendering & local POI search (mapsforge),
  offline corridor A* routing, lane guidance, alternative routes, TTS voice guidance with
  audio ducking, offline speed cameras, and optional TomTom live traffic.
- Pure-Java ADAS driver assistance (minSdk 16): USB UVC dashcams/webcams, Camera/Camera2,
  and Demo Simulation mode with Camera View, 3D Road View, and 2.5D Reality View, plus FCW,
  LDW (>= 45 km/h), pedestrian/bike, and stoplight lead-vehicle departure alerts.
- OBD-II (ELM327 via Classic Bluetooth, Wi-Fi, USB serial) live gauges, charts, voice
  alerts, and DTC reader/clearer, plus FYT (com.syu.ms) & HCN head-unit integration.
- 9 unlocked themes (Classic, Afnon Emerald Night, Aurora, Cobalto, Faro, Carbono,
  Premium Cards, Sport Cockpit, Mirage Glass), 16 languages, USB backup/restore, and an
  optional modular multi-religion faith companion (off by default).
- Pure Java, zero ads, zero trackers, no accounts.
- Fastlane metadata (10 locales including en-US, es-ES, tr-TR, ru-RU, ar, pt-BR, id,
  de-DE, fr-FR, hi-IN) is in fastlane/metadata/android.

Permissions (matching app/src/main/AndroidManifest.xml):
- INTERNET, ACCESS_NETWORK_STATE: map tiles, search, routing, optional traffic tiles,
  weather, devotional radio streams, optional GitHub update check.
- ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION: map position, turn-by-turn navigation,
  GPS speedometer, trip computer, parked-car location, local weather, astronomical times.
- READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE (maxSdk 28), READ_MEDIA_IMAGES:
  vehicle photo selection, custom wallpapers, settings/USB backup & restore, offline .map
  files, and diagnostics export.
- BLUETOOTH, BLUETOOTH_ADMIN: Bluetooth music status/controls and Classic Bluetooth OBD-II.
- ACCESS_WIFI_STATE, CHANGE_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE: Wi-Fi status toggles,
  Wi-Fi ELM327 OBD-II scanners, and local Crux Link phone-casting discovery.
- CAMERA: optional ADAS driver-assistance camera feed.
- KILL_BACKGROUND_PROCESSES: optional — stops factory mirroring apps (e.g. EasyConnection)
  that lock the USB port when Open Headunit is selected.
- GET_TASKS, REORDER_TASKS: on Android 4.x head units, detect active factory audio source
  and return to the previous app after switching audio source.
- REQUEST_INSTALL_PACKAGES, REQUEST_DELETE_PACKAGES: install Open Headunit / companion
  packages on units without a store, opt-in GitHub updater, and app drawer uninstall prompt.
- RECEIVE_BOOT_COMPLETED, SYSTEM_ALERT_WINDOW, FOREGROUND_SERVICE: optional auto-launch on
  boot (Android 10+ requires overlay permission) and foreground OBD/navigation/ADAS services.
- AccessibilityService (opt-in): reads Open Headunit notification for Android Auto cover art
  on Android 4.x where NotificationListenerService does not exist.
- NotificationListenerService (opt-in, Android 5+): now-playing info from media apps.

Network services: OpenStreetMap / OpenTopoMap / Esri (fallback), Photon, Nominatim, OSRM,
optional TomTom (routing & traffic tiles), Open-Meteo, BigDataCloud (city fallback),
download.mapsforge.org (offline maps), and GitHub (opt-in updates).
```
