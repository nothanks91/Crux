<div align="center">
<img src="fastlane/metadata/android/en-US/images/icon.png" width="96" alt="Strada-Reloaded">
<h1>Strada-Reloaded</h1>
<b>Android car head unit launcher based on <a href="https://github.com/lordnordic-debug/StradaOS">StradaOS</a>, with built-in turn-by-turn navigation, offline routing, and live traffic</b>
<br><br>
<a href="https://github.com/nothanks91/Strada-Reloaded/releases"><img src="https://img.shields.io/github/v/release/nothanks91/Strada-Reloaded?color=FE3211&label=version"></a>
<a href="https://github.com/nothanks91/Strada-Reloaded/releases"><img src="https://img.shields.io/github/downloads/nothanks91/Strada-Reloaded/total?color=FE3211&label=downloads"></a>
<img src="https://img.shields.io/badge/Android-4.1%2B-3DDC84?logo=android&logoColor=white">
<a href="LICENSE"><img src="https://img.shields.io/github/license/nothanks91/Strada-Reloaded?label=license"></a>
<br><br>
<a href="https://github.com/nothanks91/Strada-Reloaded/releases/latest"><img src="https://raw.githubusercontent.com/NeoApplications/Neo-Backup/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" width="200" alt="Get it on GitHub"></a>
</div>

---

**Strada-Reloaded** is a fork based on [**StradaOS**](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug` — a **free, ad-free, open-source** launcher (home screen) for Android car head units. It installs like a regular app, **without flashing or modifying the system**, and if you remove it everything returns to how it was. It was originally built to revive head units that claim *"Android 6"* while actually running Android 4.x underneath, and also works on modern units.

## 🚀 What's New on Top of StradaOS

Built on top of **StradaOS (v2.21.1)**, **Strada-Reloaded** adds full turn-by-turn navigation, offline search & routing, live traffic, and driving helpers directly on the home screen:

- 🧭 **Built-in Live Turn-by-Turn Navigation (`Nav`)**
  - **Go to…** destination search button and live navigation HUD directly on the home map, showing a vector maneuver icon, lane guidance strip, distance to next turn, street/instruction text, and remaining distance / ETA (with an **arrival clock time** or **remaining duration** toggle).
  - Draws the active route polyline and destination pin directly on the map, with **direction-of-travel** or **north-up** toggle, **automatic off-route rerouting**, **intermediate stops (waypoints)**, **alternative routes** (2–3 options before starting), **avoid tolls / avoid highways** preferences, and an **Open in another app** fallback (Waze, Google Maps, OsmAnd, etc.).
- 🔊 **Spoken Voice Guidance (TTS) with Audio Ducking**
  - Uses Android's built-in `TextToSpeech` engine to announce upcoming maneuvers in advance and at turns, automatically ducking music volume (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`) during prompts, with one-tap **mute / unmute** controls.
- 🔍 **Online & Offline Search + Saved Places**
  - Search addresses and places online via **Photon** and **Nominatim**, enter **GPS coordinates** directly, or search POIs, neighborhoods, and streets **offline** inside downloaded `.map` files.
  - Includes quick category shortcuts (**Fuel**, **Health**, **Parking**, **Food**), **Recent** destinations, **Home**, **Work**, **Favorites**, and **Parked car** location.
- 🗺️ **Offline `.map` Routing & Route Persistence**
  - Built-in corridor **A\* offline routing** directly over downloaded mapsforge `.map` files — generating approximate turn-by-turn steps and spoken directions with no internet connection.
  - Automatically restores your active route after restarts and caches destination routes locally with dashed off-route return guidance when offline.
- 🚦 **Live Traffic Overlay, Traffic-Aware Routing, Incidents & Speed-Based ETA**
  - Optional **live traffic flow overlay** on the map (supports light/dark themes, refreshed every 4 minutes) using a free **TomTom** API key or a custom `{z}/{x}/{y}` transparent traffic tile URL.
  - **Traffic-aware routing** via the TomTom Routing API (displaying traffic delay in ETA) and optional one-time **route incident warnings** (closures, accidents, roadworks) when calculating a route, with automatic fallback to **OSRM** (or a custom OSRM server URL) and **offline `.map` routing**.
  - **GPS speed-adjusted ETA** dynamically adapts remaining trip time based on smoothed live driving speed in slow traffic.
- 🚗 **Driving & Safety Helpers**
  - **Speed limit sign & overspeed alert:** Displays road speed limits (from `.map` `maxspeed` tags offline or OSRM/TomTom online) with configurable overspeed threshold and alert sound.
  - **Offline speed camera alerts:** Warns when approaching `highway=speed_camera` locations from your local `.map` file along the route.
  - **Trip computer:** Tracks current trip & total distance, driving time, average speed, and top speed from GPS.
  - **Remember parked car:** Automatically saves your last GPS position on power disconnect / screen off for one-tap navigation back to your car.
  - **Sunrise / sunset ("Sun") theme mode:** Calculates local sunrise/sunset times from GPS coordinates once per day for automatic day/night switching.
- 🎛️ **Additional UI & Head Unit Controls**
  - **Hide map card option:** Expands other home cards and moves the next-turn maneuver pill into the top bar.
  - **One-tap Navigate Home / Work** dock actions and an **in-app media volume control** dialog.
  - **Opt-in TLS compatibility toggle** for routing/search on older Android 4.1–9 head units.

<p align="center">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="49%">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="49%">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="49%">
<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="49%">
</p>

## ✨ Core Features (from StradaOS)

**On the Home Screen**
- 🗺️ **Live and Offline Maps:** Download your country or region map right inside the app (free, from OpenStreetMap / mapsforge) and use it without internet. Smooth GPS marker movement.
- 📲 **Android Auto & CarPlay** with one tap: launches your unit's projection app or [Open Headunit](https://github.com/andreknieriem/headunit-revived) over USB.
- 🎵 **Media Card:** Track title, artist, and progress for Bluetooth playback with large touch controls (and album art with Android Auto or local music apps).
- ⏱️ **Speedometer, Weather & Maintenance:** Digital, analog, or mixed speedometer (plus optional map gauge and dashboard offset calibration), weather forecast, clock, and oil change + custom maintenance reminders.
- 🚗 **Vehicle Photo:** Display a photo of your car on the home card (with optional background removal).

**Design Your Layout**
- Swap player left or right, show or hide the vehicle card, and fold/unfold Android Auto & CarPlay buttons.
- **Normal, compact, side-rail, or hidden** button bar (plus portrait mode for vertical Tesla-style screens and wide layouts like `1280×480`).
- **Light, dark, scheduled, or system** theme with 10 accent colors and icon pack support.

**Tailored to Your Unit**
- Customize each bar button to launch any app or head unit function, and hide unused apps from the drawer.
- 9 languages (English, Spanish, Portuguese, French, Italian, German, Malay, Arabic, and Turkish), `km/h` or `mph`.
- Settings backup & restore to local storage or USB drive. Lightweight (**under 1 MB**).

## 📥 Installation

1. Download the APK from [Releases](https://github.com/nothanks91/Strada-Reloaded/releases/latest) and copy it to your head unit (if using a USB drive, copy it to internal storage first).
2. Enable **Settings → Security → Unknown sources** and install the APK.
3. Press **Home** and select **StradaOS → Always**. An onboarding wizard guides you through the rest.

**Android Auto on head units without built-in support:** Install [Open Headunit](https://github.com/andreknieriem/headunit-revived/releases), connect your phone over USB, and tap **Android Auto**. Enable Android Auto cover art in *Settings → Music*.

**Optional Live Traffic & Traffic-Aware Routing:** Sign up for a free API key at [developer.tomtom.com](https://developer.tomtom.com/) and paste it in *Settings → Map & weather → Live traffic* (or provide your own `{z}/{x}/{y}` traffic tile URL).

## 📋 Compatibility

| Minimum | Tested on (Upstream StradaOS) |
|---|---|
| Android 4.1 (API 16), any landscape or portrait screen | Android 4.2 (Autochips AC8227, 1024×600), Android 10, and Android 17 |

Tried it on another head unit? Let us know in an [issue](https://github.com/nothanks91/Strada-Reloaded/issues).

## ❓ Frequently Asked Questions

<details><summary><b>Why is it based on StradaOS and why does StradaOS have "OS" in the name?</b></summary>
<b>Strada-Reloaded</b> builds on top of <a href="https://github.com/lordnordic-debug/StradaOS">StradaOS</a> by adding built-in turn-by-turn navigation, offline search/routing, and live traffic. In StradaOS, "OS" stands for <b>Open Source</b> (it is a launcher, not an operating system — it does not replace Android or touch system files), and "Strada" means "road" in Italian.
</details>

<details><summary><b>At startup the factory menu opens instead of Strada</b></summary>
Set Strada as your default home app: <b>Settings → System → Home screen</b>. If your head unit resets to its factory launcher after every boot, enable <b>"Open StradaOS at startup"</b> in <b>Settings → System</b>.
</details>

<details><summary><b>Why doesn't album art show for Bluetooth music?</b></summary>
Standard Bluetooth audio (AVRCP) between a phone and a head unit normally sends only track title, artist, and duration — not cover art. Album art is shown with Android Auto and music apps installed directly on the head unit.
</details>

<details><summary><b>Bluetooth music cuts out or has no sound</b></summary>
Leave the factory Bluetooth app using <b>Home</b>, not Back. Check <b>Settings → Music → Bluetooth audio</b> for options and troubleshooting help.
</details>

<details><summary><b>The map won't load, my location is missing, or routing needs internet</b></summary>
The online live map requires internet; an offline downloaded <code>.map</code> file does not. Offline search and A* routing also work directly from a downloaded <code>.map</code> file (long-distance routes without a local map require internet). If it says "No GPS signal", check that the head unit's GPS antenna is connected. Long-press the map to view diagnostics.
</details>

<details><summary><b>How do I stop using it / switch back?</b></summary>
In <b>Settings → System</b> you can switch back to the factory launcher, disable it, or uninstall it. If a screen ever goes black on certain OEM units, reboot the head unit (<b>RES</b> pinhole button or cycle vehicle ignition).
</details>

## 🔒 Privacy

No accounts, no ads, and no analytics or tracking. Your GPS location is processed on-device and sent only to the map, weather, search, or routing services you choose to use (or stays 100% on-device with offline `.map` files). See [PRIVACY.md](PRIVACY.md) for full details.

## 🤝 Contributing

Bug reports, feature ideas, pull requests, and translations are welcome — please read [CONTRIBUTING.md](CONTRIBUTING.md). If you found the underlying launcher useful, consider starring the upstream [StradaOS repository](https://github.com/lordnordic-debug/StradaOS) as well!

## 📄 License & Credits

[GNU GPL v3.0](LICENSE).

- Upstream base project: [**StradaOS**](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug` (GPL-3.0).
- Maps & geocoding: © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), OpenTopoMap, Esri, [Photon](https://photon.komoot.io/), and Nominatim; offline map reader & routing adapted from [mapsforge](https://github.com/mapsforge/mapsforge) (LGPL-3.0) with map files from [download.mapsforge.org](https://download.mapsforge.org/).
- Routing & live traffic: [OSRM](https://project-osrm.org/) and optional [TomTom](https://developer.tomtom.com/) traffic/routing APIs.
- Weather: [Open-Meteo](https://open-meteo.com).
- Android Auto integration: [Open Headunit](https://github.com/andreknieriem/headunit-revived) (GPL-3.0).
- QR codes by [Project Nayuki](https://github.com/nayuki/QR-Code-generator) (MIT). Icons by [Material Symbols](https://fonts.google.com/icons) (Apache 2.0).

Strada-Reloaded is an independent open-source project, not affiliated with Google, Apple, TomTom, or any vehicle/head unit manufacturer. *Android Auto* is a trademark of Google LLC and *CarPlay* is a trademark of Apple Inc. Do not interact with the screen while driving.
