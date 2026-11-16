# Privacy

**Crux** (`com.crux.launcher`, based on [StradaOS](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug`) has **no accounts, no ads, no trackers, and no analytics**, and does not send your data to any developer-owned servers.

## What Data Is Used and Why

| Data | Purpose | Leaves the device? |
|---|---|---|
| Location (GPS) | Speedometer, map display, turn-by-turn navigation, weather, Faith Companion offline astronomical calculations & Qibla/Jerusalem bearings, and (if enabled) oil/maintenance mileage reminders (only distance traveled is stored on-device, never location history) | For online maps, tile servers receive the map area being viewed. For online destination search or routing, coordinates/queries are sent to the search or routing provider below (nothing is sent when using offline `.map` search/routing or offline Faith Companion schedules/compass). For weather, approximate latitude and longitude are sent to [Open-Meteo](https://open-meteo.com) and, if the device lacks geocoding, to [BigDataCloud](https://www.bigdatacloud.com). |
| Now-playing track | Display the current song in the media card | No. Read locally from the system and Open Headunit notifications on-device. |
| Vehicle photo | Display it on the home card | No. Processed and stored locally on-device. |
| Installed apps list | Dock shortcuts and app drawer | No. |
| Saved places & recent routes | Home, Work, Favorites, recent destinations, and active/cached route restoration | No. Stored locally on-device. |

## Network Connections

- **Map tiles (online):** OpenStreetMap (community servers), OpenTopoMap, and Esri (fallback).
- **Offline maps:** Only if you choose *Download a map*, the `.map` file is downloaded from `download.mapsforge.org`. Afterward, map rendering, place/street search, and A* routing run offline on-device.
- **Destination search (online):** [Photon](https://photon.komoot.io/) and Nominatim (`nominatim.openstreetmap.org`) when searching online.
- **Turn-by-turn routing (online):** [OSRM](https://project-osrm.org/) (`router.project-osrm.org`, `routing.openstreetmap.de`), or **TomTom Routing API** only if you configure your own TomTom API key.
- **Live traffic layer (optional):** **TomTom** Traffic Flow tiles only if you configure your own TomTom API key, or a custom `{z}/{x}/{y}` traffic tile URL if you specify one.
- **Weather:** Open-Meteo (and BigDataCloud for city name fallback).
- **Live Devotional Radio (optional):** Only when you tap Play on a station in the Faith Companion radio player does Crux stream audio directly from the selected broadcaster (`backup.qurango.net` or the listed Christian, Jewish, Hindu devotional, or Sikh Gurbani station stream).
- **Update checks:** GitHub (`api.github.com`, `raw.githubusercontent.com`) and jsDelivr. Can be disabled in *Settings → About*.

## Permissions

- **Accessibility Service** ("Android Auto album art"): listens only to Open Headunit notifications to read cover art. Optional.
- **Notification Access** (Android 5+): reads now-playing media metadata. Optional.
- **Storage:** selects a vehicle photo, saves/restores settings backups (`Crux-backup`), and reads/writes offline `.map` files (`Download/Crux`, with legacy `Download/StradaOS` read support). Optional.

Diagnostic exports (`CruxDiag`) from *Settings → System → Export diagnostics* are saved to local storage and are shared only if you choose to send them.
