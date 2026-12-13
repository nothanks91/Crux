<div align="center">
<img src="fastlane/metadata/android/en-US/images/icon.png" width="96" alt="Crux">
<h1>Crux</h1>
<b>Free, ad-free, open-source Android car head unit launcher (Android 4.1+ to 17) with offline navigation, pure-Java ADAS vision, OBD-II telemetry, 9 unlocked themes, and a multi-faith driving companion.</b>
<br><br>
<a href="https://github.com/nothanks91/Crux/releases"><img src="https://img.shields.io/github/v/release/nothanks91/Crux?color=FE3211&label=version" alt="Version"></a>
<a href="https://github.com/nothanks91/Crux/releases"><img src="https://img.shields.io/github/downloads/nothanks91/Crux/total?color=FE3211&label=downloads" alt="Downloads"></a>
<img src="https://img.shields.io/badge/Android-4.1%2B-3DDC84?logo=android&logoColor=white" alt="Android 4.1+">
<a href="LICENSE"><img src="https://img.shields.io/github/license/nothanks91/Crux?label=license" alt="License"></a>
<br><br>
<a href="https://nothanks91.github.io/Crux/"><img src="https://img.shields.io/badge/Live_Demo_%26_Website-FE3211?style=for-the-badge&logo=googlechrome&logoColor=white" alt="Live Demo & Website"></a>
<a href="https://nothanks91.github.io/Crux/press.html"><img src="https://img.shields.io/badge/Press_%26_Creator_Kit-1E2128?style=for-the-badge" alt="Press & Creator Kit"></a>
<br><br>
<a href="https://github.com/nothanks91/Crux/releases/latest"><img src="https://raw.githubusercontent.com/NeoApplications/Neo-Backup/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" width="190" alt="Get it on GitHub"></a>
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/nothanks91/Crux"><img src="docs/badge_obtainium.png" width="190" alt="Get it on Obtainium"></a>
</div>

---

**Crux** (`com.crux.launcher`) installs like a regular app—**no flashing or root required**—and revives older Android 4.1+ head units while running smoothly up to Android 17. Based on [**StradaOS**](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug` (GPL-3.0).

<p align="center">
  <img src="site/img/og.png" alt="Crux Android Car Head Unit Launcher" width="860">
</p>

## 📸 Preview

<table>
  <tr>
    <td align="center" width="33%"><img src="site/img/tema-mirage-oscuro-en.webp" alt="Mirage Glass Theme"><br><sub><b>Mirage Glass Theme (All 9 Free)</b></sub></td>
    <td align="center" width="33%"><img src="site/img/nav-guiada-en.webp" alt="Turn-by-Turn Navigation"><br><sub><b>Offline Turn-by-Turn Navigation</b></sub></td>
    <td align="center" width="33%"><img src="site/img/obd-panel-en.webp" alt="OBD-II Vehicle Telemetry"><br><sub><b>OBD-II Gauges &amp; DTC Diagnostics</b></sub></td>
  </tr>
</table>

> **Try it in your browser:** Visit the [**Interactive Head-Unit Simulator**](https://nothanks91.github.io/Crux/#demo) on the Crux website.

---

## ⚡ Why Crux?

| Feature | **Crux** | Typical Paid Car Launchers |
|---|---|---|
| **Price &amp; Paywalls** | **100% Free** · All 9 themes unlocked | $5–$20+ or recurring subscriptions |
| **Ads, Accounts &amp; Tracking** | **Zero** | Ad-supported or cloud telemetry |
| **Source Code** | **Open Source (GPL-3.0)** | Closed source |
| **Legacy Android 4.1–4.4 Radios** | **Supported (Min SDK 16)** | Usually dropped (Android 6–8+) |
| **Offline Navigation + A\* Routing** | **Built-in (`.map` + lane &amp; TTS HUD)** | Requires external navigation app |
| **Pure-Java ADAS Vision** | **Built-in (USB UVC / Camera2 / Demo)** | Not included |
| **OBD-II Gauges &amp; DTC Reader** | **Built-in (BT / Wi-Fi / USB)** | Paid add-on or separate app |

---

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
- **🎨 9 Unlocked Themes & Deep Customization**
  - **All Themes Included:** Classic, **Afnon** (Emerald Night), **Aurora**, **Cobalto**, **Faro**, **Carbono**, **Premium Cards**, **Sport Cockpit**, and **Mirage Glass** (with custom wallpapers & car colors).
  - Resizable dock (4–10 buttons, normal/compact/side/hidden), custom icon packs (Nova/ADW), idle screen clock/speedometer, portrait & wide-screen layouts, and local/USB backup & restore.
- **🕌⛪🕍🛕☬ Multi-Religion Faith Companion** *(Off by default · zero overhead)*
  - Supports **Islam**, **Christianity**, **Judaism**, **Hinduism**, and **Sikhism**: offline astronomical prayer/devotion schedules, Hijri/Hebrew/Panchang/Nanakshahi/Liturgical calendars, Qibla/Mizrach compasses, automatic travel prayers (+ TTS), nearest place-of-worship finder, and live devotional/Quran radio stations.
- **🎵 Media, Phone & Global Support**
  - **Crux Link** phone mirroring, Bluetooth/AVRCP/notification track & album art, Android Auto (Open Headunit) & CarPlay shortcuts, weather forecast, **16 languages** (`en`, `es`, `ar`, `ur`, `id`, `hi`, `ru`, `zh`, `fr`, `de`, `it`, `pt`, `ms`, `tr`, `hu`, `pl`), and built-in GitHub auto-updater.

---

## 📦 Distribution & Installation

1. **Direct APK (GitHub Releases):** Download **`Crux-X.Y.Z.apk`** from [GitHub Releases](https://github.com/nothanks91/Crux/releases/latest) (or `Crux-beta.apk` from the [`beta` prerelease](https://github.com/nothanks91/Crux/releases/tag/beta) to test side-by-side).
2. **Automatic Updates via Obtainium:** Tap [**Add to Obtainium**](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/nothanks91/Crux) on Android 5+ units.
3. **USB Sideload (Legacy Android 4.1+ Head Units):** Copy the APK to a USB drive, move it to **internal storage** with your unit's file manager, enable *Install unknown apps*, install, and set Crux as your default Home app in **Settings → System → Default launcher**.
4. **Optional Companion Packs:**
   - **ADAS Tier 2 Neural Pack:** See [`companion/crux-adas-engine/`](companion/crux-adas-engine/) for enhanced neural detection on supported hardware.
   - **Phone Screen Mirroring:** Download the Link companion APK from Releases to cast your phone screen over local Wi-Fi hotspot.

- **Website & Interactive Demo:** [nothanks91.github.io/Crux](https://nothanks91.github.io/Crux/)
- **Press & Creator Kit:** [nothanks91.github.io/Crux/press.html](https://nothanks91.github.io/Crux/press.html)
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
