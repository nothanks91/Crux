# How to Test Without a Car Head Unit

There are three testing tiers, from fastest to most realistic.

## 1. Automated Emulator Tests (on each change)

Every push to `main` touching `app/` triggers the emulator test workflow (`.github/workflows/smoke-tests.yml`):

- Installs the debug build on **Android 4.1 (API 16), 4.4 (19), 5.0 (21), 6.0 (23), 7.0 (24), 9 (28), 11 (30), and 14 (34)** emulators at **1024×600** head-unit resolution.
- Opens each screen (wizard, home, dock menu, app list, Settings → Shortcuts, Music, Map, About, music list, all apps, updated dock) and captures screenshots.
- **Fails if the app crashes or freezes** on any of those Android versions (`CRASHES.txt`).
- Screenshots, logcat, and crash logs are pushed to the `pruebas` branch with one folder per Android version.

The test script is `.github/scripts/smoke.sh`. Debug builds accept `--es prueba VALUE` to jump directly to specific screens or demos (e.g., `nav-demo`; see `testHook` in `Main.java`, `.debug` builds only).

## 2. Debug Build on a Phone (minutes)

Each push to `main` builds a debug APK (`com.crux.launcher.debug`), which installs alongside the release build without replacing or overwriting it:

- On your phone: download and install the APK (enable *Install unknown apps* for your browser), open the debug app, and **rotate the phone to landscape** (enable auto-rotate). If Android asks which launcher to use on Home, keep your normal launcher as default and launch the test build from its app icon.
- Useful for testing dock customization, preferred apps, settings, onboarding wizard, map/navigation/traffic, and weather. Not suitable for testing factory car radio, reverse camera, head-unit Bluetooth hardware, or USB Android Auto host mode.

## 3. On the Car Head Unit (hardware-dependent features)

Anything involving factory radio, reverse camera, OEM Bluetooth services, or USB Android Auto should be tested directly on the head unit.

## Publishing a Release

When testing passes: increment `versionCode`/`versionName` in `app/build.gradle`, add changelog notes, and push a tag or commit. `release.yml` builds/signs the release APK, creates the GitHub Release, and updates `update.json`.
