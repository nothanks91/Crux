<div align="center">
<img src="fastlane/metadata/android/en-US/images/icon.png" width="96" alt="Crux">
<h1>Crux</h1>
<b>Free, ad-free, open-source Android car head unit launcher (Android 4.1+) with built-in navigation, ADAS vision, OBD-II, unlocked themes, and a multi-faith driving companion.</b>
<br><br>
<a href="https://github.com/nothanks91/Crux/releases"><img src="https://img.shields.io/github/v/release/nothanks91/Crux?color=FE3211&label=version"></a>
<a href="https://github.com/nothanks91/Crux/releases"><img src="https://img.shields.io/github/downloads/nothanks91/Crux/total?color=FE3211&label=downloads"></a>
<img src="https://img.shields.io/badge/Android-4.1%2B-3DDC84?logo=android&logoColor=white">
<a href="LICENSE"><img src="https://img.shields.io/github/license/nothanks91/Crux?label=license"></a>
<br><br>
<a href="https://github.com/nothanks91/Crux/releases/latest"><img src="https://raw.githubusercontent.com/NeoApplications/Neo-Backup/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" width="200" alt="Get it on GitHub"></a>
</div>

---

**Crux** (`com.crux.launcher`) installs like a regular app—**no flashing or root required**—and revives older Android 4.1+ head units while running smoothly up to Android 17. Based on [**StradaOS**](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug` (GPL-3.0).

## ✨ Features

- **🧭 Built-in Navigation & Offline Maps**
  - Live turn-by-turn HUD with lane guidance, vector maneuvers, waypoints, alternative routes, avoid tolls/highways, and TTS voice guidance with media audio ducking.
  - **100% Offline `.map` Support:** Download country maps in-app (mapsforge) for offline rendering, POI/address search, and corridor A\* routing.
  - **Live Traffic & Safety:** Optional TomTom live traffic overlay, traffic-aware routing, incident warnings, speed-limit sign, overspeed alerts, and offline speed camera alerts.
- **📷 ADAS Driver Assistance (`Min SDK 16` · Pure Java)**
  - **Camera Sources:** Plug-and-play USB UVC dashcams/webcams, Android `Camera`/`Camera2` (External HAL), and built-in **Demo Simulation** mode.
  - **3 Visual Modes:** **Camera View** (live feed + HUD), **3D Road View** (30 FPS Canvas perspective), and **Reality View** (2.5D `OfflineMap` buildings & routes fused with live detections).
  - **Alerts & Tier 2:** Forward Collision (FCW), speed-gated Lane Departure (LDW `>= 45 km/h`), Pedestrian/Bike alerts, Stoplight Lead-Vehicle Departure, interactive Horizon/Hood calibration, thermal throttling, and optional downloadable **Tier 2 Neural Pack** (`companion/crux-adas-engine/`).
- **🔧 Vehicle Telemetry, OBD-II & Maintenance**
  - **OBD-II (ELM327):** Bluetooth, Wi-Fi, and USB serial support with live engine gauges, charts, voice alerts, and DTC fault-code reader/clearer.
  - **Head-Unit & Trip:** FYT (`com.syu.ms`) & HCN telemetry, GPS Trip Computer, parked-car location saver, GPS odometer, and oil/custom maintenance reminders.
- **🎨 7 Unlocked Themes & Deep Customization**
  - **All Themes Included:** Classic, **Afnon** (Emerald Night), **Aurora**, **Cobalto**, **Faro**, **Carbono**, **Premium Cards**, **Sport Cockpit**, and **Mirage Glass** (with custom wallpapers & car colors).
  - Resizable dock (4–10 buttons, normal/compact/side/hidden), custom icon packs (Nova/ADW), idle screen clock/speedometer, portrait & wide-screen layouts, and local/USB backup & restore.
- **🕌⛪🕍🛕☬ Multi-Religion Faith Companion** *(Off by default · zero overhead)*
  - Supports **Islam**, **Christianity**, **Judaism**, **Hinduism**, and **Sikhism**: offline astronomical prayer/devotion schedules, Hijri/Hebrew/Panchang/Nanakshahi/Liturgical calendars, Qibla/Mizrach compasses, automatic travel prayers (+ TTS), nearest place-of-worship finder, and live devotional/Quran radio stations.
- **🎵 Media, Phone & Global Support**
  - **Crux Link** phone mirroring, Bluetooth/AVRCP/notification track & album art, Android Auto (Open Headunit) & CarPlay shortcuts, weather forecast, **16 languages** (`en`, `es`, `ar`, `ur`, `id`, `hi`, `ru`, `zh`, `fr`, `de`, `it`, `pt`, `ms`, `tr`, `hu`, `pl`), and built-in GitHub auto-updater.

---

## 📦 Installation & Quick Links

1. Download **`Crux-X.Y.Z.apk`** from [GitHub Releases](https://github.com/nothanks91/Crux/releases/latest) (or `Crux-beta.apk` from the [`beta` prerelease](https://github.com/nothanks91/Crux/releases/tag/beta) to test alongside release).
2. Install on your head unit via USB drive or browser (allow *Install unknown apps* if prompted).
3. Optional: Set Crux as your default Home app in **Settings → System → Default launcher**.

- **Testing & Emulator Docs:** [docs/PRUEBAS.md](docs/PRUEBAS.md)
- **Privacy Policy:** [PRIVACY.md](PRIVACY.md) — *No accounts, no ads, no tracking.*
- **Contributing:** [CONTRIBUTING.md](CONTRIBUTING.md)

---

## 📄 License & Credits

Licensed under [**GNU GPL v3.0**](LICENSE).

- **Upstream Base:** [**StradaOS**](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug` (GPL-3.0).
- **Maps, Routing & Weather:** © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), [mapsforge](https://github.com/mapsforge/mapsforge) (LGPL-3.0), [Photon](https://photon.komoot.io/), Nominatim, [OSRM](https://project-osrm.org/), [TomTom](https://developer.tomtom.com/), [Open-Meteo](https://open-meteo.com).
- **Other:** [Open Headunit](https://github.com/andreknieriem/headunit-revived) (GPL-3.0), [Project Nayuki QR](https://github.com/nayuki/QR-Code-generator) (MIT), [Material Symbols](https://fonts.google.com/icons) (Apache 2.0).

*Crux is an independent open-source project, not affiliated with Google, Apple, TomTom, or any vehicle/head unit manufacturer. Do not interact with the screen while driving.*
