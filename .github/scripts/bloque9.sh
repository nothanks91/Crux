#!/bin/bash
# Milestone 9 (v2.21): custom dialogs, translated diagnostics, backup/restore, French, and portrait layouts.
# Usage: bloque9.sh API APK OUT_DIR
API=$1; APK=$2; OUT=$3; mkdir -p $OUT
PKG=com.crux.launcher.debug
ACT=$PKG/com.crux.launcher.Main
adb wait-for-device
for i in $(seq 1 100); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 3; done
sleep 15
adb shell input keyevent 82 || true
size() {
  if [ "$API" -ge 18 ]; then adb shell wm size $1; adb shell wm density 160
  else adb shell am display-size $1; adb shell am display-density 160; fi
  sleep 6
}
size 1024x600
if [ "$API" -ge 23 ]; then adb install -r -g "$APK" | tail -1; else adb install -r "$APK" | tail -1; fi
shot() {
  rm -f /tmp/shot.png; rm -rf /tmp/emushot; mkdir -p /tmp/emushot
  adb shell screencap -p /data/local/tmp/s.png >/dev/null 2>&1 && adb pull /data/local/tmp/s.png /tmp/shot.png >/dev/null 2>&1
  if [ ! -s /tmp/shot.png ] || [ "$(stat -c %s /tmp/shot.png)" -lt 15000 ]; then
    adb emu screenrecord screenshot /tmp/emushot >/dev/null 2>&1; sleep 2
    f=$(ls -t /tmp/emushot/*.png 2>/dev/null | head -1)
    [ -n "$f" ] && cp "$f" /tmp/shot.png
  fi
  [ -s /tmp/shot.png ] && cp /tmp/shot.png "$OUT/$1.png" && echo "shot $1"
}
go() { adb shell am start -n $ACT --es prueba "$1" >/dev/null; sleep "${2:-5}"; }
back() { adb shell input keyevent 4; sleep 2; }
adb shell am start -n $ACT --es prueba saltar >/dev/null; sleep 25
go idioma:en 6; go tema:oscuro 6; go inicio 4
go demo-aceite 5; go demo-mant 5; go pista-demo 4; go vel:62 3

# Landscape: custom dialogs & features
shot h01-home
go boton:2 4; shot h02-dialog-list; back
go elegir:2 5; shot h03-dialog-apps; back
go aviso-aceite 4; shot h04-dialog-alert; back
go diag-reproductor 4; shot h05-diag-player-en; back
go compat 4; shot h06-compatibility; back
go fecha 4; shot h07-date; back
go hora 4; shot h08-time; back
go tiempo-mant 4; shot h09-text-input; back; back
go ayuda-bt 4; shot h10-long-text; back
go menu-mant 4; shot h11-maintenance-menu; back
go ajustes:9 5; shot h12-settings-system
go copia-guardar 6; shot h13-backup-save; back; back
go copia-prueba 6
go copia-restaurar 8; shot h14-backup-restore; back
go inicio 3
go idioma:es 6; go diag-reproductor 4; shot h15-diag-player-es; back
go diag-mapa 4; shot h16-diag-map-es; back
go idioma:fr 6; go inicio 3; shot h17-home-fr
go diag-reproductor 4; shot h18-diag-player-fr; back
go ajustes:9 5; shot h19-settings-fr
go inicio 3; go idioma:ar 6; go diag-reproductor 4; shot h20-diag-player-ar; back
go idioma:en 6; go tema:claro 6; go boton:2 4; shot h21-dialog-light; back
go fecha 4; shot h22-date-light; back
go asistente 4; shot h23-wizard-language; back
adb shell am start -n $ACT --es prueba saltar >/dev/null; sleep 6
go tema:oscuro 6; go inicio 3

# Portrait 768x1024 (vertical head unit)
# Android 4.1 emulator cannot resize dynamically: uses simulated display mode
if [ "$API" -ge 18 ]; then size 768x1024; else go sim:6 6; fi
go inicio 6; go pista-demo 4; go vel:62 3; shot v01-portrait
go diseno:izq 5; go pista-demo 3; shot v02-player-left
go diseno:der 4; go diseno:sinauto 5; go pista-demo 3; go vel:62 3; shot v03-no-vehicle
go diseno:conauto 4; go diseno:sinreproductor 5; go vel:62 3; shot v04-no-player
go diseno:sinauto 5; shot v05-map-only
go diseno:base 5; go diseno:compacta 5; go diseno:botones-10 5; go pista-demo 3; shot v06-compact-10-buttons
go diseno:base 5; go diseno:sinbarra 5; go pista-demo 3; shot v07-no-dock
go diseno:base 5; go diseno:velo-2 5; go pista-demo 3; go vel:85 3; shot v08-hybrid-speedo
go diseno:base 5; go ajustes:3 5; shot v09-settings
go ajustes:9 5; shot v10-settings-system
go inicio 3; go cajon 5; shot v11-drawer; back
go boton:2 4; shot v12-dialog; back
go diag-reproductor 4; shot v13-diagnostics; back
go fecha 4; shot v14-date; back
go tema:claro 6; go pista-demo 3; go vel:62 3; shot v15-portrait-light
go tema:oscuro 6

# Portrait 1080x1920
if [ "$API" -ge 18 ]; then size 1080x1920; else go sim:7 6; fi
go inicio 6; go pista-demo 4; go vel:62 3; shot w01-portrait-1080
go diseno:sinauto 5; go pista-demo 3; shot w02-no-vehicle
go diseno:conauto 4; go diseno:sinreproductor 5; shot w03-no-player
go diseno:base 5; go ajustes:5 5; shot w04-settings
go inicio 3

# Back to landscape
if [ "$API" -ge 18 ]; then size 1024x600; else go sim:0 6; fi
go inicio 6; go pista-demo 3; shot h30-home-restored
# v2.21.1: fullscreen immersive mode & speedometer calibration
go diseno:base 5; go velofix:+5% 3; go vel:60 3; shot x01-speed-plus-5
go velofix:0 3
go barra:1 6; shot x02-system-bars-hidden
go ajustes:1 5; shot x03-settings-vehicle
go ajustes:3 5; adb shell input swipe 600 500 600 100 400; sleep 1; adb shell input swipe 600 500 600 100 400; sleep 2; shot x04-settings-display
go barra:0 5; go inicio 4; shot x05-bars-restored
adb shell "run-as $PKG cat files/crashes.txt" > "$OUT/crashes.txt" 2>/dev/null || true
adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime: (java|Caused|\tat com.crux)" | tail -60 > $OUT/logcat.txt
if grep -q "com.crux" $OUT/logcat.txt; then echo "CRASH" > $OUT/CRASHES.txt; fi
grep "TEST backup: ok=true" "$OUT/crashes.txt" || echo "no backup test result"
ls -l $OUT
