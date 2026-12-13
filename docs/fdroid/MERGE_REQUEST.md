## Abstract for new app inclusion

**Crux** (`com.crux.launcher`, based on **StradaOS** by `lordnordic-debug`, GPL-3.0) is a free, ad-free, open-source home screen launcher for Android car head units (Android 4.1+ / `minSdk 16` up to Android 17). It replaces generic factory menus without root or flashing, reviving legacy Chinese "Android 6+" head units (many actually running Android 4.2.2 on Autochips AC8227/FYT/HCN) while running smoothly on modern screens.

Key features:
- **Built-in Turn-by-Turn Navigation & Offline `.map` Support:** mapsforge rendering, local POI/address search, offline corridor A* routing, lane guidance, TTS voice guidance with media audio ducking, offline speed camera alerts, and optional TomTom live traffic.
- **Pure-Java ADAS Driver Assistance (`minSdk 16`):** Plug-and-play USB UVC dashcams/webcams, `Camera`/`Camera2`, and Demo Simulation mode with Camera View, 3D Road View (30 FPS), and 2.5D Reality View, plus FCW, LDW (`>= 45 km/h`), pedestrian/bike, and stoplight departure alerts.
- **OBD-II & Head-Unit Telemetry:** ELM327 support over Classic Bluetooth, Wi-Fi, and USB serial (live gauges, charts, voice alerts, DTC reader/clearer) plus FYT (`com.syu.ms`) & HCN hardware integration, parked-car location saver, GPS trip computer, and maintenance reminders.
- **9 Unlocked Themes & 16 Languages:** Classic, Afnon (Emerald Night), Aurora, Cobalto, Faro, Carbono, Premium Cards, Sport Cockpit, and Mirage Glass — all free, with custom icon packs and USB backup/restore.
- **Modular Multi-Religion Faith Companion (Off by default):** Zero overhead when off; supports Islam, Christianity, Judaism, Hinduism, and Sikhism.

Note on `prebuild`: The repository includes a legacy prebuilt companion APK in `link/StradaOS-Link.apk`. The F-Droid recipe runs `prebuild: rm -rf ../link` before building so no prebuilt proprietary binary enters the F-Droid build tree.
*(Before opening the MR on `fdroiddata`, update `commit:` in `com.crux.launcher.yml` to the exact full SHA of the tagged release.)*

## Checklist

### Policy
- [x] The app complies with the inclusion policy. Pay special attention to Quality point 6.
- [x] The upstream app author (`lordnordic-debug`, GPL-3.0) is credited in README, metadata, and about screen.
- [x] The app source code repo contains Fastlane metadata in `fastlane/metadata/android/` with `en-US` and 9 additional locales.

### Merge Request Setup
- [x] Title format: `New app: Crux`
- [x] Metadata file named `metadata/com.crux.launcher.yml` with LF line endings.
- [x] `dependenciesInfo { includeInApk false; includeInBundle false }` is set in `app/build.gradle`.
- [x] Unsigned release APK builds cleanly without environment keystore (`./gradlew assembleRelease`).
- [x] Anti-feature declared: `NonFreeNet` (optional TomTom live traffic/routing and Esri/BigDataCloud fallbacks).
- [x] In-app GitHub update checker is opt-in and clearly explains its update source.

/label ~"New App"
