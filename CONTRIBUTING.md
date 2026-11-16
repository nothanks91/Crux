# Contributing

Thank you for helping improve **Crux** (based on [StradaOS](https://github.com/lordnordic-debug/StradaOS) by `lordnordic-debug`)! 🚗

## Reporting Issues
Use the [issue templates](../../issues/new/choose). The most helpful details to include are:
- App version and the head unit's **real Android version / API level** (*Settings → About*).
- Photos or screenshots of the head unit screen.
- Exported diagnostics (*Settings → System → Export diagnostics*, `CruxDiag` folder).

## Translating the App

You don't need to code to translate Crux (English is the native source language):

1. Copy `app/src/main/assets/i18n/es.txt` (or `fr.txt` / `ar.txt`) to `xx.txt` (ISO language code).
2. Each line is `english<TAB>translation`. **Only translate the part after the tab**; keep the English source key before the tab exact, character for character.
3. Preserve placeholders: `{}` (runtime value such as a number or name), `{z}/{x}/{y}`, `%s`, `%d`, and `\n` (line break). Lines starting with `#` are comments.
4. Open a pull request with that file, and optionally add `app/src/main/res/values-xx/strings.xml` and register the language in `I18n.java` (`CODES`, `NAMES`, `locFor()`, `datePattern()`, and `digits()`).

Missing lines fall back to the English source text, so partial translations are still helpful.

## Building

Requirements: JDK 17 and the Android SDK.

```bash
./gradlew assembleDebug
# Output APK: app/build/outputs/apk/debug/
```

## Code Rules
- **Android 4.1 (API 16) compatibility:** any newer API must be guarded behind `if (Build.VERSION.SDK_INT >= ...)`.
- Java 8 **without lambdas**, `java.util.Objects`, or `StandardCharsets` (not available on API 16–18).
- No Google Play Services or heavy third-party SDK dependencies.
- UI is laid out programmatically on a scaled `1024×600` (or portrait `720×...`) virtual canvas (see `Main.place()`).

## Project Structure

```
app/src/main/java/com/crux/launcher/
  Main.java          home screen, navigation HUD, companion card, settings, dialogs
  Faith.java         modular multi-religion companion engine (Off, Islam, Christianity, Judaism, Hinduism, Sikhism)
  FaithRadio.java    unified live devotional radio player for all supported faiths
  Prayer.java        offline astronomical solar engine, Hijri dates, Qibla compass, Safar & alerts
  QuranRadio.java    curated Quran radio station definitions & MediaPlayer helper
  I18n.java          English-native runtime i18n engine supporting 14 languages
  LiveMapView.java   live/offline map tiles, route overlay, traffic tile layer, dark mode
  Nav.java           turn-by-turn navigation, Photon/Nominatim/offline search, OSRM/TomTom/A* routing, TTS, ETA
  OfflineMap.java    mapsforge .map reader, tile renderer, offline search & worship POIs, corridor A* router
  NowPlaying.java    now-playing track (Android 4.x + player/Bluetooth broadcasts)
  MediaWatcher.java  now-playing track on Android 5+ (MediaSession)
  BtBridge.java      direct integration with factory Bluetooth apps (Autochips/Clinkway)
  NotifArt.java      Android Auto album art from Open Headunit notifications
  Weather.java       weather & forecasts (Open-Meteo)
  Updates.java       release update checks (GitHub Releases)
  CarPhoto.java      background removal and car photo framing
  Backup.java        settings and car photo backup/restore (Crux & legacy StradaOS backups)
  Gauge.java         analog/mixed speedometer gauge view
  Dlg.java / TB.java custom themed dialog & translation wrapper
  Modern.java        Android 10+ home role helper & SAF helpers
  Net.java           TLS 1.2/1.3 compatibility and HTTP helpers for Android 4.x–9
app/src/hiddenapi/   Android 4.x hidden API compile-time stubs (not packaged into APK)
app/src/legacy/      RcDisplay: legacy class loaded via reflection
```

## Releasing a Version (Maintainers)
1. Bump `versionCode` and `versionName` in `app/build.gradle`.
2. Add `changelogs/X.Y.Z.md` and `fastlane/metadata/android/*/changelogs/<versionCode>.txt`.
3. Commit and push to `main` (or push a `vX.Y.Z` tag).
4. GitHub Actions builds and signs the APK (`Crux-X.Y.Z.apk`), creates the GitHub Release, and updates `update.json`.
