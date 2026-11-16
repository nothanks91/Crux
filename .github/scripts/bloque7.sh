#!/bin/bash
# Milestone 7 (v2.19): dock button count & size, native app icons, icon packs, hidden dock, and text size.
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
[ -s pack.apk ] && adb install -r pack.apk | tail -1
adb shell am start -n $ACT --es prueba saltar >/dev/null; sleep 25
go idioma:en 6; go tema:oscuro 6; go inicio 4
shot 01-home
go diseno:botones-10 5; shot 02-ten-buttons
go diseno:botones-4 5; shot 03-four-buttons
go diseno:botones-7 4; go diseno:iconos-2 5; shot 04-large-icons
go diseno:iconos-0 5; shot 05-small-icons
go diseno:base 4; go diseno:compacta 4; go diseno:botones-10 4; go diseno:iconos-2 5; shot 06-compact-10-large
go diseno:base 4; go diseno:lateral 4; go diseno:botones-10 5; shot 07-sidebar-10
go diseno:sinnombres 5; shot 08-sidebar-10-no-labels
go diseno:base 4; go diseno:sinbarra 5; shot 09-hidden-dock
go diseno:base 4; go diseno:estiloapps 5; shot 10-app-icons
go pack:com.donnnno.arcticons 8; shot 11-icon-pack
go cajon 5; shot 12-drawer-icon-pack
adb shell input keyevent 4; sleep 2; go inicio 3
go diseno:base 4; prefs_clear=1
go diseno:letra-3 5; shot 13-text-xl
go ajustes:2 6; shot 14-text-xl-settings
go inicio 3; go diseno:letra-0 5; shot 15-text-s
go diseno:base 4
go ajustes:4 6; shot 16-shortcuts
adb shell input swipe 640 300 640 300 50; sleep 1
go inicio 3; go idioma:es 6; go diseno:botones-9 5; shot 17-es-9-buttons; go idioma:en 6; go diseno:base 4
adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime: (java|Caused|\tat com.crux)" | tail -40 > $OUT/logcat.txt
if grep -q "com.crux" $OUT/logcat.txt; then echo "CRASH" > $OUT/CRASHES.txt; fi
ls -l $OUT
