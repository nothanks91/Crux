# Changelog

## Strada-Reloaded (on top of StradaOS 2.21.1)
- **Built-in Live Turn-by-Turn Navigation:** Integrated map search ("Go to…"), maneuver HUD with vector turn icons & lane guidance, live distance/ETA (remaining time or arrival clock time), route polyline & destination pin, automatic off-route rerouting, intermediate stops (waypoints), alternative routes, avoid tolls/highways options, and "Open in another app" fallback.
- **Spoken Voice Guidance with Audio Ducking:** Built-in `TextToSpeech` turn prompts that automatically duck music volume (`AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`), with mute/unmute toggle.
- **Online & Offline Search + Saved Places:** Online geocoding (Photon & Nominatim), direct coordinate parsing, offline POI/place/street search inside downloaded `.map` files, category shortcuts (Fuel, Health, Parking, Food), Recent destinations, Home, Work, Favorites, and Parked car location.
- **Offline `.map` Routing & Route Persistence:** Corridor A* routing directly over local mapsforge `.map` files with turn-by-turn steps and TTS, active route persistence across restarts, and cached destination routes with dashed off-route return guidance.
- **Live Traffic Overlay, Incidents & Traffic-Aware Routing:** Optional live traffic tile layer (TomTom free API key or custom `{z}/{x}/{y}` URL), TomTom traffic-aware routing with delay tracking in ETA, one-time TomTom route incident warnings, OSRM (or custom OSRM URL) & offline `.map` fallback, and smoothed live GPS speed ETA adjustment.
- **Driving Helpers & UI Controls:** Speed limit sign & configurable overspeed alert, offline `.map` speed camera alerts, GPS trip computer (distance, driving time, average/top speed), automatic parked car location on power disconnect, sunrise/sunset ("Sun") theme mode, hide map card with top-bar turn pill, Navigate Home/Work dock actions, in-app media volume control, and opt-in TLS compatibility for older Android 4.1–9 head units.

---

# Upstream StradaOS History

Detailed release notes for earlier StradaOS versions are in [`changelogs/`](changelogs) and `fastlane/metadata/android/en-US/changelogs/`.

## 2.21.1 — True Fullscreen & Speedometer Correction
- Optional system navigation bar hiding (Android 4.4+) and speedometer GPS offset correction (`km/h`, `mph`, or percentage).

## 2.21.0 — Portrait Layout, Backups & French
- Vertical layout for portrait Tesla-style screens, local/USB settings backup & restore, launch an app on startup, rounded custom dialogs, translated diagnostics, and French (9 languages total).

## 2.20.0 – 2.20.1 — Speedometer Gauges & Custom Maintenance
- Analog and mixed speedometer gauges, optional map gauge overlay, and custom km/time maintenance reminders with icons.

## 2.19.0 — Customizable Dock & Icon Packs
- Configurable dock count (4–10), icon sizing, real app icons on the dock, icon pack support, hidden dock mode, and font scaling.

## 2.18.0 — Flexible Home Cards & Detailed Weather
- Configurable Android Auto / CarPlay buttons, expandable weather details (12-hour & 5-day), optional vehicle card / media player hiding, and configurable navigation button size/side.

## 2.17.0 — Scheduled/System Theme, Wi-Fi/BT Icons & Arabic
- Light/dark/scheduled/system theme switching, top status bar Wi-Fi & Bluetooth toggles, compact dock improvements, side rail placement, Arabic and Malay support.

## 2.16.0 — In-App Offline Map Downloads
- Built-in mapsforge country/region `.map` downloader and offline vector map tile renderer.

## 2.15.0 — Home Layout Customization
- Swap player left/right, hide vehicle card (moving speed/oil to top bar), collapsible Android Auto / CarPlay buttons, and compact/side button bar.

## 2.14.0 — Smarter Playback, Offline Cache & Exit Launcher
- Media player follows the actively playing app, swipeable track controls, offline map tile caching fixes, drawer uninstall option, and "Exit StradaOS" options.

## 2.10.0 – 2.13.0 — Oil Reminder, Wide Layouts & App Hiding
- GPS odometer & oil change reminder, heading-up map rotation, wide-screen support, `km/h`/`mph` toggle, hidden apps in drawer, and Italian/German languages.

## 2.9.4 — F-Droid Readiness
- F-Droid / IzzyOnDroid support with opt-in GitHub update notices.

## 2.9.3 — Home Screen First
- "Bluetooth Audio" no longer opens automatically on boot; experimental auto-switch to Bluetooth off by default; home ▶ switches audio to Bluetooth.

## 2.9.2 — Reliable Updates & Compatibility
- Multi-source update checks, automatic Bluetooth audio from radio, and in-app compatibility table (*Settings → System*).

## 2.9.1 — Bluetooth Audio Fix
- Fixed play after pause with automatic Bluetooth audio switching.

## 2.9.0 — Bluetooth Audio Without Opening Factory App
- Direct playback controls for Clinkway/Autochips head units and Bluetooth diagnostics.

## 2.8.0 — First Public Release
- Open-sourced on GitHub (GPL-3.0) with GitHub release update notices and QR download links.

## 2.7
- Redesigned sidebar Settings with categories, dark/light/auto themes, weather (`°C`/`°F`), and map brightness.

## 2.1 – 2.6 · StradaOS
- StradaOS branding & icon, Android 5+ media session & Android 7+ compatibility, multi-source live map with diagnostics, Android Auto / CarPlay buttons, and EasyConnection USB conflict protection.

## 2.0
- Universal release: onboarding wizard, vehicle photo background removal, and accent colors.

## 1.0 – 1.9 · Picanto Launcher (Prototype)
- Initial home screen, media card with album art, Bluetooth (Autochips) and Android Auto track detection, and Android 4.1 compatibility.
