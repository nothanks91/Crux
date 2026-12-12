#!/bin/bash
# Emulator smoke test: installs the debug/beta APK, opens each screen, captures screenshots,
# and checks for crashes/ANRs and automated diagnostic invariants. Usage: smoke.sh API APK OUT_DIR
API=$1; APK=$2; OUT=$3
PKG=com.crux.launcher.debug
ACT=$PKG/com.crux.launcher.Main
mkdir -p "$OUT"
adb wait-for-device
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 3; done
sleep 10
adb shell input keyevent 82 || true

# Car head-unit display: 1024x600, density 160
if [ "$API" -ge 18 ]; then adb shell wm size 1024x600; adb shell wm density 160
else adb shell am display-size 1024x600; adb shell am display-density 160; fi
sleep 5

shot() {
  # Capture in /data/local/tmp (/sdcard on Android 4.4-5 emulators can be read-only).
  # Fall back to emulator screenshot when screencap returns blank (Android 4.1 software GPU).
  rm -f /tmp/shot.png; rm -rf /tmp/emushot; mkdir -p /tmp/emushot
  adb shell screencap -p /data/local/tmp/s.png >/dev/null 2>&1 && adb pull /data/local/tmp/s.png /tmp/shot.png >/dev/null 2>&1
  if [ ! -s /tmp/shot.png ] || [ "$(stat -c %s /tmp/shot.png)" -lt 15000 ]; then
    adb emu screenrecord screenshot /tmp/emushot >/dev/null 2>&1; sleep 2
    f=$(ls -t /tmp/emushot/*.png 2>/dev/null | head -1)
    [ -n "$f" ] && cp "$f" /tmp/shot.png
  fi
  [ -s /tmp/shot.png ] && cp /tmp/shot.png "$OUT/$1.png"
}
go() {  # Launch Crux with an internal test command ("prueba") and wait
  adb shell am start -n $ACT --es prueba "$1" >/dev/null
  sleep "${2:-6}"
}
back() { adb shell input keyevent 4; sleep 2; }

if [ "$API" -ge 23 ]; then adb install -r -g "$APK"; else adb install -r "$APK"; fi
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION >/dev/null 2>&1 || true
adb logcat -c

adb shell am start -n $ACT >/dev/null; sleep 12
shot 01-wizard
back
go saltar 10;      shot 02-home
go boton:3;        shot 03-button-menu
back
go elegir:3;       shot 04-pick-app
back
go ajustes:4;      shot 05-settings-dock
go ajustes:8;      shot 06-settings-music
go ajustes:7;      shot 07-settings-map
go ajustes:8;      shot 08-settings-about
go musica;         shot 09-pick-music
back
go cajon;          shot 10-all-apps
go inicio 4
# Home launcher: prompt, system chooser/list, and Settings -> System
go aviso-inicio;   shot 18-home-prompt
back
go fijar-inicio 5; shot 19-home-chooser
back; back
go ajustes:7;      shot 20-settings-system
go ajustes:5;      shot 21-settings-map-performance
# Map diagnostics with GPS status reason
go diag-mapa;      shot 22-map-diag
back
# Simulated wide display modes and real 1920x720 wide screen
go sim:3 6;        shot 23-sim-1920x720
go sim:4 6;        shot 24-sim-2000x1200
# Home layouts
go sim:0 4
go diseno:izq 6;      shot 43-layout-player-left
go diseno:sinauto 6;  shot 44-layout-no-vehicle
go diseno:compacta 6; shot 45-layout-compact
go diseno:plegar 6;   shot 46-layout-aa-collapsed
go diseno:lateral 6;  shot 47-layout-sidebar
go pista-demo 3;      shot 53-sidebar-track
go ajustes:2 5;       shot 51-sidebar-settings
back
go cajon 6;           shot 52-sidebar-drawer
back
go sim:5 6;           shot 48-sim-1280x480-sidebar
go diseno:base 6;     shot 49-sim-1280x480-normal
go diseno:lateral 6;  shot 50-sim-1280x480-sidebar-full
go diseno:base 4
go sim:0 4
if [ "$API" -ge 18 ]; then adb shell wm size 1920x720; adb shell wm density 240; else adb shell am display-size 1920x720; adb shell am display-density 240; fi
sleep 5
go inicio 8;       shot 25-wide-1920x720-home
go ajustes:2;      shot 26-wide-1920x720-settings
go inicio 3
if [ "$API" -ge 18 ]; then adb shell wm size 1024x600; adb shell wm density 160; else adb shell am display-size 1024x600; adb shell am display-density 160; fi
sleep 6
go inicio 4
go verificar-apk 8
# Languages: home and settings in English, Portuguese, Italian, German
go idioma:en 6;    shot 12-en-home
go ajustes:4;      shot 13-en-settings-shortcuts
go elegir:3;       shot 14-en-pick-app
back
go idioma:pt 6;    shot 15-pt-home
go ajustes:2;      shot 16-pt-settings-appearance
go ajustes:8;      shot 17-pt-about
go idioma:en 6
go idioma:it 6;    shot 27-it-home
go ajustes:2;      shot 28-it-settings-appearance
go idioma:de 6;    shot 29-de-home
go ajustes:5;      shot 30-de-settings-map
go idioma:en 6
# Oil change reminder & GPS odometer simulation
go demo-aceite 8;  shot 31-oil-home
go odo-sim 4
go menu-aceite 4;  shot 32-oil-menu
back
go ajustes:1;      shot 33-oil-settings
go aviso-aceite 8; shot 34-oil-prompt
back
go unidad:mph 8;   shot 35-oil-mph
go unidad:auto 6
go ultimo-aceite 4; shot 38-oil-last
back
go ultimo-alto 4;  shot 39-oil-check
back
go unidad-aceite 4; shot 40-oil-unit
back
go unidad:auto 4
# Hidden drawer apps
go ocultar-demo 8; shot 41-drawer-with-hidden
go ocultas 5;      shot 42-hidden-apps
back
go ocultar-limpiar 3
# Map orientation by bearing
go rumbo:1 10;     shot 36-map-bearing
go ajustes:5;      shot 37-settings-orientation
go rumbo:0 6
# Dock button 3 set to Music and button 4 to a custom app label
go demo-barra 10;  shot 11-home-dock-custom
go inicio 3

adb logcat -d > "$OUT/logcat.txt"
adb shell "run-as $PKG cat files/crashes.txt" > "$OUT/crashes.txt" 2>/dev/null || true
grep -E "FATAL EXCEPTION|ANR in com.crux" -A 30 "$OUT/logcat.txt" > "$OUT/fatal_crashes.txt"
if grep -q "com.crux" "$OUT/fatal_crashes.txt"; then
  echo "::error::API $API: Crux crashed or hit ANR (see fatal_crashes.txt)"
  exit 1
fi
if ! grep -q "TEST verify-apk: own=true other=false" "$OUT/crashes.txt"; then
  echo "::error::API $API: APK signature verification returned unexpected result"; grep "verify-apk" "$OUT/crashes.txt" || true; exit 1
fi
if ! grep -q "TEST odo-sim: ok=true" "$OUT/crashes.txt"; then
  echo "::error::API $API: GPS odometer simulation did not accumulate distance properly"; grep "odo-sim" "$OUT/crashes.txt" || true; exit 1
fi
rm -f "$OUT/fatal_crashes.txt"
echo "API $API: no crashes"
