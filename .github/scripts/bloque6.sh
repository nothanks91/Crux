#!/bin/bash
# Milestone 6 (v2.18): connectivity buttons, weather card + forecast details, hiding speed/oil/player,
# navigator button size/side, and Appearance settings.
API=$1; OUT=$2; mkdir -p $OUT
PKG=com.crux.launcher.debug
ACT=$PKG/com.crux.launcher.Main
adb wait-for-device
for i in $(seq 1 100); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 3; done
sleep 15
adb shell input keyevent 82 || true
if [ "$API" -ge 23 ]; then adb install -r -g beta.apk | tail -1; else adb install -r beta.apk | tail -1; fi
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
adb shell am start -n $ACT --es prueba saltar >/dev/null; sleep 25
go idioma:en 6; go tema:oscuro 6; go inicio 4
sleep 20   # allow weather fetch to complete
shot 01-home
go diseno:conexion-aa 5; shot 02-only-android-auto-weather
go diseno:conexion-cp 5; shot 03-only-carplay-weather
go diseno:conexion-none 5; shot 04-no-buttons-wide-weather
go clima 4; shot 05-weather-detail
adb shell input swipe 640 480 640 160 500; sleep 2; shot 06-weather-detail-bottom
adb shell input keyevent 4; sleep 2
go diseno:base 4
go diseno:sinvelocidad 5; shot 07-no-speed
go diseno:sinauto 5; shot 08-no-speed-no-card
go diseno:base 4; go diseno:sinaceite 5; shot 09-no-oil
go diseno:base 4; go diseno:sinreproductor 5; shot 10-no-player
go diseno:sinauto 5; shot 11-no-player-no-card
go diseno:base 4; go diseno:nav-1 5; shot 12-nav-large
go diseno:nav-2 4; go diseno:navizq 5; shot 13-nav-xlarge-left
go diseno:nav-3 5; shot 14-nav-hidden
go diseno:base 4
go tema:claro 6; go diseno:conexion-aa 5; shot 15-light-only-aa
go diseno:base 4; go tema:oscuro 6
go ajustes:2 6; adb shell input swipe 640 480 640 200 500; sleep 2; shot 16-appearance
adb shell input swipe 640 480 640 200 500; sleep 2; shot 17-appearance-bottom
go inicio 4; go idioma:es 6; go diseno:conexion-none 5; shot 18-es-weather; go clima 4; shot 19-es-detail
adb shell input keyevent 4; sleep 2; go idioma:en 6; go diseno:base 4
adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime: (java|Caused|\tat com.crux)" | tail -40 > $OUT/logcat.txt
if grep -q "AndroidRuntime: \tat com.crux\|com.crux" $OUT/logcat.txt; then echo "CRASH" > $OUT/CRASHES.txt; fi
ls -l $OUT
