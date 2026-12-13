## Abstract for new app inclusion

**Crux** (`com.crux.launcher`) is a free, ad-free, open-source (GPL-3.0) home screen launcher for Android car head units (Android 4.1+, zero third-party Gradle dependencies). It is a fork of [StradaOS](https://github.com/lordnordic-debug/StradaOS) with all dashboard themes unlocked, English-native UI, built-in ADAS Vision (USB dashcam UVC & XUFS live streaming, 3D Road & Reality modes), offline OpenStreetMap maps & A* routing, live OSM speed limits & road alerts, OBD-II diagnostics, and an optional modular Faith Companion.

- **Pure FOSS build:** No Google Play Services, no Google Play Billing, no ads, no trackers, no prebuilt APKs or proprietary binaries.
- **Store-friendly updates:** When installed from F-Droid / Droid-ify / Neo Store, the built-in GitHub update checker is disabled by default (`Updates.fromFdroid()`) and requires explicit user opt-in.
- **Anti-feature declared:** `NonFreeNet` (optional Esri map tiles / BigDataCloud fallback / optional user-supplied TomTom API key).

## Checklist

### Policy

- [x] The app complies with the inclusion policy.
- [x] The original app author has been notified / GPL-3.0 fork with full attribution.
- [x] The upstream app source code repo contains Fastlane metadata (`fastlane/metadata/android/en-US/`) with title, short/full description, icon, screenshots, and changelog.

### Metadata

- [x] Metadata is in `metadata/com.crux.launcher.yml`.
- [x] Valid YAML with LF line endings.
- [x] Pure FOSS build from source (`subdir: app`, `gradle: yes`), unsigned release APK for F-Droid signing.
- [x] Only the latest version (`3.5.0`, `versionCode 67`) is included.
- [x] `commit` points to the exact commit hash of the `v3.5.0-fdroid` tag.

/label ~"New App"
