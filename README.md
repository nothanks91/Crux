<div align="center">
<img src="fastlane/metadata/android/en-US/images/icon.png" width="96" alt="Crux">
<h1>Crux</h1>
<b>Android car head unit launcher based on <a href="https://github.com/lordnordic-debug/StradaOS">StradaOS</a>, with built-in turn-by-turn navigation, offline routing, live traffic, and a multi-religion driving companion</b>
<br><br>
<a href="https://github.com/nothanks91/Strada-Reloaded/releases"><img src="https://img.shields.io/github/v/release/nothanks91/Strada-Reloaded?color=FE3211&label=version"></a>
<a href="https://github.com/nothanks91/Strada-Reloaded/releases"><img src="https://img.shields.io/github/downloads/nothanks91/Strada-Reloaded/total?color=FE3211&label=downloads"></a>
<img src="https://img.shields.io/badge/Android-4.1%2B-3DDC84?logo=android&logoColor=white">
<a href="LICENSE"><img src="https://img.shields.io/github/license/nothanks91/Strada-Reloaded?label=license"></a>
<br><br>
<a href="https://github.com/nothanks91/Strada-Reloaded/releases/latest"><img src="https://raw.githubusercontent.com/NeoApplications/Neo-Backup/034b226cea5c1b30eb4f6a6f313e4dadcbb0ece4/badge_github.png" width="200" alt="Get it on GitHub"></a>
</div>

---

**Crux** (`com.crux.launcher`) is an independent, **free, ad-free, open-source** Android car head unit launcher built on top of [**StradaOS**](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug`. It installs like a regular app — **without flashing or modifying the system** — and if you remove it everything returns to how it was. Originally built to revive head units that report *"Android 6+"* while running Android 4.x underneath (`minSdk 16`), Crux also runs smoothly on modern units up to Android 17.

## 🚀 What's Added in Crux on Top of StradaOS

Built on top of **StradaOS (v2.21.1)**, **Crux** adds built-in turn-by-turn navigation, offline search & routing, live traffic, a toggleable multi-religion companion, and an English-native core across **14 languages**:

- 🕌⛪🕍🛕☬ **Modular Multi-Religion Faith Companion (`Off` by choice · zero overhead when off)**
  - Choose your active tradition in **Settings → Home screen** or **Settings → Companion**: **Off**, **Islam**, **Christianity**, **Judaism**, **Hinduism**, or **Sikhism**.
  - **Islam:** 100% offline astronomical prayer times (7 calculation methods, Standard & Hanafi Asr), **Hijri** calendar with moon-sighting offset, **Iftar/Suhoor** & **Jumu'ah** badges, **Qibla** vehicle-relative compass & Kaaba distance, **Safar (Travel Qasr > 80 km)** detection, automatic/on-demand **Du'a al-Safar** (Arabic, transliteration, translation & TTS), and **16 live Quran Radio stations**.
  - **Christianity:** Liturgical seasons (Advent, Christmas, Lent, Eastertide, Pentecost), solar prayer hours (Morning, Midday, Evening Vespers, Night Compline), safe-driving prayer (Psalm 121:8 + TTS), nearest Church search, and Christian Radio stations.
  - **Judaism:** Hebrew calendar & festivals (Shabbat, Rosh Hashanah, Yom Kippur, Sukkot, Hanukkah, Purim, Passover), **Zmanim** daily times (including Candle Lighting & Havdalah), **Mizrach (Jerusalem)** compass, **Tefilat HaDerech** wayfarer's prayer, nearest Synagogue search, and Jewish Radio.
  - **Hinduism:** Lunar **Panchang** (Tithi & Paksha, Ekadashi, Purnima, Amavasya), auspicious daily windows (Brahma Muhurta, Suryodaya, Abhijit Muhurta, Rahu Kaal, Sandhya), **Shubh Yatra** safe-journey mantra, nearest Temple search, and Devotional Radio.
  - **Sikhism:** **Nanakshahi** solar calendar & Vaisakhi, **Nitnem** windows (Amrit Vela, Asa Di Var, Rehras Sahib, Kirtan Sohila), **Ardas Shabad** travel prayer, nearest Gurdwara search, and **Gurbani Radio** (Harmandir Sahib Live, SikhNet, Sukhmani Sahib).
  - Flexible countdown display: **Top bar & home card**, **Top bar only**, **Home card only**, or **Hidden**.
- 🧭 **Built-in Live Turn-by-Turn Navigation (`Nav`)**
  - **Go to…** destination search button and live navigation HUD directly on the home map, showing a vector maneuver icon, lane guidance strip, distance to next turn, street/instruction text, and remaining distance / ETA (**arrival clock time** or **remaining duration** toggle).
  - Draws active route polyline & destination pin on the map with **direction-of-travel** or **north-up** toggle, **automatic off-route rerouting**, **intermediate stops (waypoints)**, **alternative routes**, **avoid tolls / avoid highways** options, and **Open in another app** fallback (Waze, Google Maps, OsmAnd, etc.).
- 🔊 **Spoken Voice Guidance (TTS) with Audio Ducking**
  - Uses Android's built-in `TextToSpeech` engine to announce upcoming turns, travel prayers, and reminders while automatically ducking media audio (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`), with one-tap **mute / unmute** controls.
- 🔍 **Online & Offline Search + Saved Places**
  - Search addresses & places online via **Photon** and **Nominatim**, enter **GPS coordinates**, or search POIs, places of worship (`masjid`, `church`, `synagogue`, `temple`, `gurdwara`), neighborhoods, and streets **offline** inside downloaded `.map` files.
  - Quick category pills (**Fuel**, **Health**, **Parking**, **Food**, plus your active faith's nearest **Place of Worship**), **Recents**, **Home**, **Work**, **Favorites**, and **Parked car** location.
- 🗺️ **Offline `.map` Routing & Route Persistence**
  - Built-in corridor **A\* offline routing** directly over downloaded mapsforge `.map` files — generating approximate turn-by-turn steps and spoken directions without internet.
  - Automatically restores active routes after restarts and caches destination routes locally with dashed off-route return guidance.
- 🚦 **Live Traffic Overlay, Traffic-Aware Routing, Incidents & Speed-Based ETA**
  - Optional **live traffic flow overlay** (light/dark themes) via free **TomTom** API key or custom `{z}/{x}/{y}` transparent traffic tile URL.
  - **Traffic-aware routing** and **route incident warnings** (closures, accidents, roadworks) via TomTom, with automatic **OSRM** (or custom OSRM server) and offline `.map` fallback, plus **GPS speed-adjusted ETA**.
- 🚗 **Driving & Safety Helpers**
  - **Speed limit sign & overspeed alert** (`.map` `maxspeed` tags offline or OSRM/TomTom online) with configurable threshold and alert sound.
  - **Offline speed camera alerts** from local `.map` files, **GPS trip computer**, **automatic parked car saving**, **sunrise / sunset ("Sun") theme mode**, **hide map card** option (with top-bar turn pill), **Navigate Home / Work** shortcuts, **in-app volume dialog**, and **TLS compatibility toggle** for Android 4.1–9 head units.
- 🌐 **English-Native UI & 14 Languages**
  - Full English source strings with updated translations in **14 languages**: **English**, **Spanish**, **Arabic**, **Urdu**, **Indonesian**, **Hindi**, **Russian**, **Chinese**, **French**, **German**, **Italian**, **Portuguese**, **Malay**, and **Turkish**.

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
- 🎵 **Media Card:** Track title, artist, and progress for Bluetooth playback, live devotional radio streams, or Android Auto / local music apps with album art.
- ⏱️ **Speedometer, Weather & Maintenance:** Digital, analog, or mixed speedometer (plus optional map gauge and dashboard calibration), weather forecast, clock, and oil change + custom maintenance reminders.
- 🚗 **Vehicle Photo:** Display a photo of your car on the home card (with automatic background removal).

**Design Your Layout**
- Swap player left or right, show or hide the vehicle card, and fold/unfold Android Auto & CarPlay buttons.
- **Normal, compact, side-rail, or hidden** button bar (plus portrait mode for vertical Tesla-style screens and wide layouts like `1280×480`).
- **Light, dark, scheduled, or system** theme with 12 accent colors and icon pack support.

**Tailored to Your Unit**
- Customize each bar button to launch any app or head unit function, and hide unused apps from the drawer.
- `km/h` or `mph` units, settings backup & restore to local storage or USB drive (also compatible with legacy `StradaOS-backup` files). Lightweight (**under 1 MB**).

## 📥 Installation

1. Download the APK (`Crux-*.apk`) from [Releases](https://github.com/nothanks91/Strada-Reloaded/releases/latest) and copy it to your head unit (if using a USB drive, copy it to internal storage first).
2. Enable **Settings → Security → Unknown sources** and install the APK (`com.crux.launcher` installs cleanly alongside legacy `com.stradaos.launcher`).
3. Press **Home** and select **Crux → Always**. An onboarding wizard guides you through the rest.

**Android Auto on head units without built-in support:** Install [Open Headunit](https://github.com/andreknieriem/headunit-revived/releases), connect your phone over USB, and tap **Android Auto**. Enable Android Auto cover art in *Settings → Music*.

**Optional Live Traffic & Traffic-Aware Routing:** Sign up for a free API key at [developer.tomtom.com](https://developer.tomtom.com/) and paste it in *Settings → Map & weather → Live traffic* (or provide your own `{z}/{x}/{y}` traffic tile URL).

## 📋 Compatibility

| Minimum | Tested on (Upstream StradaOS) |
|---|---|
| Android 4.1 (API 16), any landscape or portrait screen | Android 4.2 (Autochips AC8227, 1024×600), Android 10, and Android 17 |

Tried Crux on another head unit? Let us know in an [issue](https://github.com/nothanks91/Strada-Reloaded/issues).

## ❓ Frequently Asked Questions

<details><summary><b>How does Crux relate to StradaOS?</b></summary>
<b>Crux</b> builds upon <a href="https://github.com/lordnordic-debug/StradaOS">StradaOS</a> by <code>lordnordic-debug</code> (licensed under GNU GPL-3.0). On top of StradaOS's lightweight Android 4.1+ head unit shell, Crux adds built-in turn-by-turn navigation, offline A* routing, live traffic, the modular Multi-Religion Faith Companion, a refreshed identity/logo, and full English-native localization in 14 languages.
</details>

<details><summary><b>At startup the factory menu opens instead of Crux</b></summary>
Set Crux as your default home app: <b>Settings → System → Home screen</b>. If your head unit resets to its factory launcher after every boot, enable <b>"Open Crux at startup"</b> in <b>Settings → System</b>.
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

No accounts, no ads, and no analytics or tracking. Your GPS location is processed on-device and sent only to the map, weather, search, or routing services you choose to use (or stays 100% on-device with offline `.map` files and the offline Faith Companion astronomical engine). See [PRIVACY.md](PRIVACY.md) for full details.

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

Crux is an independent open-source project, not affiliated with Google, Apple, TomTom, or any vehicle/head unit manufacturer. *Android Auto* is a trademark of Google LLC and *CarPlay* is a trademark of Apple Inc. Do not interact with the screen while driving.
