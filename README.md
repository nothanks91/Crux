<div align="center">
<img src="fastlane/metadata/android/en-US/images/icon.png" width="96" alt="Crux">
<h1>Crux</h1>
<b>Free, ad-free, open-source Android car head unit launcher (Android 4.1+ to 17) with Horizon Glass UI, seamless pure-Java ADAS vision, expanded OBD-II telemetry, offline turn-by-turn navigation, 12 unlocked themes, and a multi-faith companion.</b>
<br><br>
<a href="https://github.com/nothanks91/Crux/releases"><img src="https://img.shields.io/github/v/release/nothanks91/Crux?color=FE3211&label=version" alt="Version"></a>
<a href="https://github.com/nothanks91/Crux/releases"><img src="https://github.com/nothanks91/Crux/releases/total?color=FE3211&label=downloads" alt="Downloads" style="display:none"></a><a href="https://github.com/nothanks91/Crux/releases"><img src="https://img.shields.io/github/downloads/nothanks91/Crux/total?color=FE3211&label=downloads" alt="Downloads"></a>
<img src="https://img.shields.io/badge/Android-4.1%2B-3DDC84?logo=android&logoColor=white" alt="Android 4.1+">
<a href="LICENSE"><img src="https://img.shields.io/github/license/nothanks91/Crux?label=license" alt="License"></a>
<br><br>
<a href="https://nothanks91.github.io/Crux/"><img src="https://img.shields.io/badge/Website_%26_Simulator-FE3211?style=for-the-badge&logo=googlechrome&logoColor=white" alt="Website & Simulator"></a>
<a href="https://nothanks91.github.io/Crux/press.html"><img src="https://img.shields.io/badge/Press_%26_Kit-1E2128?style=for-the-badge" alt="Press & Creator Kit"></a>
<br><br>
<a href="https://github.com/nothanks91/Crux/releases/latest"><img src="https://raw.githubusercontent.com/NeoApplications/Neo-Backup/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" width="190" alt="Get it on GitHub"></a>
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/nothanks91/Crux"><img src="docs/badge_obtainium.png" width="190" alt="Get it on Obtainium"></a>
</div>

---

**Crux** (`com.crux.launcher`) installs like a regular APK—**no root, flashing, or accounts required**—reviving legacy Android 4.1+ head units while scaling smoothly to modern displays up to Android 17. Built on [**StradaOS**](https://github.com/lordnordic-debug/StradaOS) (GPL-3.0).

<p align="center">
  <img src="site/img/crux-horizon.jpg" alt="Crux Horizon Glass Default Theme with Seamless ADAS and Live Navigation" width="880">
</p>

## 📸 Flagship Modular Themes

<table>
  <tr>
    <td align="center" width="33%"><img src="site/img/crux-horizon.jpg" alt="Horizon Glass Default Theme"><br><sub><b>Horizon Glass (Default)</b><br>Full-bleed map, merged translucent sidebar, greeting & weather pill</sub></td>
    <td align="center" width="33%"><img src="site/img/crux-apex.jpg" alt="Apex Cockpit Theme"><br><sub><b>Apex Cockpit</b><br>Borderless 3D ADAS driving stage, live map & 2x2 quick launch</sub></td>
    <td align="center" width="33%"><img src="site/img/crux-bento.jpg" alt="Bento Grid Theme"><br><sub><b>Bento Grid</b><br>Left icon rail, wide horizontal music bar & editable 2x2 tiles</sub></td>
  </tr>
</table>

> **Interactive Simulator:** Try the head-unit UI directly in your browser at [**nothanks91.github.io/Crux**](https://nothanks91.github.io/Crux/#demo).

---

## 🚀 How Crux Differs from StradaOS

| Capability | **Crux** | Upstream **StradaOS** |
|---|---|---|
| **Home Themes & Customization** | **12 themes unlocked free**, led by editable **Horizon Glass (Default)**, **Apex Cockpit**, **Bento Grid**, and **Afnon** — tap `⋮` or long-press any widget slot to swap modules | Paid theme paywalls; fixed layouts on Classic & Aurora |
| **Pure-Java ADAS Vision** | **Built-in (`Min SDK 16`)**: **Camera HUD**, **30 FPS Seamless 3D Road** (your car color, headlights, FCW/LDW/LVDA/pedestrian alerts), **2.5D Reality Mode**, USB UVC (`libuvc` ISOC + proprietary XCDVR), and optional **Tier 2 Neural Pack** | Not included |
| **OBD-II Diagnostics** | **Expanded live gauges**: 6-slot customizable dashboard, Boost/Vac (`MAP - BARO`), Power/Torque, `L/100 km`/`km/L`/`MPG` economy, 0–100 km/h timer, Mode-22 CAN probing (`ATFT`/`KNOCK`), **global left-edge swipe-right**, and full ECUs scan | Basic Coolant, RPM, Volt & DTC reader |
| **Multi-Faith Companion** | **Optional (Off by default)**: 6-prayer/devotion strip (Fajr through Isha), Islam, Christianity, Judaism, Hinduism, Sikhism, offline lunar/sacred calendars, Qibla compass, travel prayers & devotional radio | Not included |
| **Streamlined Settings & Media** | **7 organized tabs**, upgraded Horizon-default onboarding wizard, fast iTunes-first online album art (on by default), and road-snapped turn-by-turn HUD on all Crux themes | 12+ fragmented menus |
| **Pure-FOSS Distribution** | Separate pure-FOSS **`fdroid` branch** alongside direct GitHub APKs and **Crux Link** phone mirroring | Play Store / GitHub |

---

## ✨ All Core Features

- **🎨 Horizon Glass & Modular Dashboards (12 Themes Free)**
  - **New Modular Flagships:** **Horizon Glass** (default: full-bleed map, merged translucent left sidebar with hairline divider, top-middle `Hi <Name> · Greeting · Weather` pill, music & dock), **Apex Cockpit**, and **Bento Grid**. Every slot swaps live between **ADAS**, **Map**, **OBD**, **Cluster**, **Music**, **Faith**, **Weather**, **Quick Tiles**, **Vehicle**, or **Full-height Expand**.
  - **All Classic & Style Themes Unlocked:** Classic, Afnon (Emerald Night), Aurora, Cobalto, Faro, Carbono, Premium Cards, Sport Cockpit, and Mirage Glass — dark, light, solar, or headlight-synced (`FYT`).
- **📷 Pure-Java ADAS Driver Assistance (`API 16+`)**
  - **Sources:** USB UVC / ISOC webcams & dashcams, proprietary `XCDVR` handling, internal `Camera`/`Camera2`, and built-in Demo Simulation.
  - **3 Modes:** **Camera View**, **Seamless 3D Road** (illuminated top-down sedan, headlight beams, lane & distance halos), and **2.5D Reality View** fusing offline `.map` buildings and Nav routes.
  - **Safety & Calibration:** FCW, speed-gated LDW (`>= 45 km/h`), pedestrian/bicycle alerts, lead-vehicle departure alert, interactive horizon/hood calibration, and optional **Tier 2 Neural Engine** (`companion/crux-adas-engine/`).
- **🧭 Built-in Offline Navigation (`OSRM` + `.map` A\*)**
  - Road-snapped vector route drawing with Turn-by-Turn `navHud` banner across Horizon, Apex, Bento, and classic themes.
  - In-app country `.map` downloads (mapsforge) for offline rendering, POI search, and offline A\* routing, plus optional TomTom live traffic overlay, overspeed/camera alerts, alternative routes, and TTS voice ducking.
- **🔧 Expanded OBD-II & Head-Unit Integration**
  - **Global swipe-right** from the left edge anywhere in Crux to slide open the Vehicle Panel.
  - Bluetooth Classic (SPP), Wi-Fi, and USB serial (`CH340`/`FTDI`/`PL2303`/`CP2102`) ELM327 support with 13-language DTC code diagnostics, optional BYO-key AI explanations, FYT (`com.syu.ms`) & HCN telemetry, trip fuel stats, and maintenance alerts.
- **🎵 Audio, Phone & Global Support**
  - Fast online album art lookup, Bluetooth/AVRCP controls, **Crux Link** wireless phone mirroring, Open Headunit wired Android Auto, CarPlay launcher integration, **16 languages**, USB backup/restore, and in-app GitHub auto-updater (with QR fallback for offline units).

---

## 📦 Installation & Companion Packs

1. **GitHub Releases APK:** Download **`Crux-X.Y.Z.apk`** from [**Latest Release**](https://github.com/nothanks91/Crux/releases/latest) (or `Crux-beta.apk` side-by-side).
2. **Automatic Updates via Obtainium:** [**Add Crux to Obtainium**](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/nothanks91/Crux) on Android 5+ units.
3. **USB Sideload (Android 4.1+ Head Units):** Copy the APK to USB, move it to **internal storage** with your file manager, install, and set **Crux → Always** as your Home app.
4. **Optional Add-ons:**
   - **ADAS Tier 2 Neural Pack:** [`companion/crux-adas-engine/`](companion/crux-adas-engine/) for companion neural object & lane detection.
   - **Crux Link APK:** Cast your phone screen (Maps, Waze, media) over Wi-Fi hotspot directly inside Crux.

- **Website & Simulator:** [nothanks91.github.io/Crux](https://nothanks91.github.io/Crux/)
- **Press Kit:** [nothanks91.github.io/Crux/press.html](https://nothanks91.github.io/Crux/press.html)
- **Privacy Policy:** [PRIVACY.md](PRIVACY.md) *(Zero ads, accounts, or telemetry)*
- **Testing Guide:** [docs/PRUEBAS.md](docs/PRUEBAS.md) · **Contributing:** [CONTRIBUTING.md](CONTRIBUTING.md)

---

## 📄 License & Credits

Licensed under [**GNU GPL v3.0**](LICENSE).

- **Upstream Base:** [**StradaOS**](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug` (GPL-3.0).
- **Maps, Routing & Weather:** © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), [mapsforge](https://github.com/mapsforge/mapsforge) (LGPL-3.0), [Photon](https://photon.komoot.io/), Nominatim, [OSRM](https://project-osrm.org/), [TomTom](https://developer.tomtom.com/), [Open-Meteo](https://open-meteo.com).
- **Other Libraries:** [Open Headunit](https://github.com/andreknieriem/headunit-revived) (GPL-3.0), [Project Nayuki QR](https://github.com/nayuki/QR-Code-generator) (MIT), [Material Symbols](https://fonts.google.com/icons) (Apache 2.0).

*Crux is an independent open-source project and is not affiliated with Google, Apple, TomTom, or any vehicle/head-unit manufacturer. Do not operate the touchscreen while driving.*
