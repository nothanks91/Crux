#!/bin/bash
# Offline map emulator test: pushes colombia.map, tests in-app download + pause/resume,
# cuts internet, and captures offline map screenshots across zoom levels and themes.
API=${API:-30}
PKG=com.crux.launcher.debug
ACT=$PKG/com.crux.launcher.Main
OUT=salida; mkdir -p $OUT
adb wait-for-device
for i in $(seq 1 100); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 3; done
sleep 15
adb shell input keyevent 82 || true
if [ "$API" -ge 23 ]; then adb install -r -g beta.apk | tail -1; else adb install -r beta.apk | tail -1; fi
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION >/dev/null 2>&1 || true
adb shell pm grant $PKG android.permission.READ_EXTERNAL_STORAGE >/dev/null 2>&1 || true
adb shell mkdir -p /sdcard/Download
t0=$(date +%s); adb push colombia.map /sdcard/Download/colombia.map | tail -1; echo "push: $(( $(date +%s) - t0 )) s"
adb shell ls -l /sdcard/Download/
( while true; do adb emu geo fix -75.5680 6.2442 >/dev/null 2>&1; adb emu geo fix -75.5680 6.2442 1495 8 1 >/dev/null 2>&1; sleep 2; done ) &
GEO=$!
shot() {
  # On Android 4.1 emulators screencap returns black; fall back to emulator screenshot
  rm -f /tmp/shot.png; rm -rf /tmp/emushot; mkdir -p /tmp/emushot
  adb shell screencap -p /data/local/tmp/s.png >/dev/null 2>&1 && adb pull /data/local/tmp/s.png /tmp/shot.png >/dev/null 2>&1
  if [ ! -s /tmp/shot.png ] || [ "$(stat -c %s /tmp/shot.png)" -lt 15000 ]; then
    adb emu screenrecord screenshot /tmp/emushot >/dev/null 2>&1; sleep 2
    f=$(ls -t /tmp/emushot/*.png 2>/dev/null | head -1)
    [ -n "$f" ] && cp "$f" /tmp/shot.png
  fi
  [ -s /tmp/shot.png ] && cp /tmp/shot.png "$OUT/$1.png"; echo "shot $1"
}
go() { adb shell am start -n $ACT --es prueba "$1" >/dev/null; sleep "${2:-5}"; }
adb shell am start -n $ACT --es prueba saltar >/dev/null; sleep 20
go idioma:en 6; go unidad:kmh 4
adb shell pm grant $PKG android.permission.WRITE_EXTERNAL_STORAGE >/dev/null 2>&1 || true
# In-app map download: continent/country list, pause and resume
go mapa-lista 12; shot download-1-continents; adb shell input keyevent 4; sleep 2
go mapa-lista:south-america/ 12; shot download-2-countries; adb shell input keyevent 4; sleep 2
go mapa-descargar:south-america/guyana.map 6
adb shell am start -n $ACT --es prueba mapa-pausar >/dev/null; sleep 3
echo "paused:"; adb shell ls -l /sdcard/Download/Crux/ 2>&1
go mapa-continuar 2
for i in $(seq 1 60); do
  adb shell ls /sdcard/Download/Crux/guyana.map >/dev/null 2>&1 && ! adb shell ls /sdcard/Download/Crux/ | grep -q part && break
  [ $i = 3 ] && { go ajustes:5 3; adb shell input swipe 600 500 600 100 400; sleep 1; adb shell input swipe 600 500 600 100 400; sleep 2; shot download-3-progress; }
  sleep 3
done
echo "completed:"; adb shell ls -l /sdcard/Download/Crux/ 2>&1
adb shell input keyevent 4; sleep 2
kill $GEO 2>/dev/null
( for i in $(seq 1 12); do adb emu geo fix -58.1551 6.8013 >/dev/null 2>&1; sleep 2; done ) &
GY=$!
sleep 8; go mapa-zoom:16 20; shot download-4-guyana-map
wait $GY
( while true; do adb emu geo fix -75.5680 6.2442 >/dev/null 2>&1; adb emu geo fix -75.5680 6.2442 1495 8 1 >/dev/null 2>&1; sleep 2; done ) &
GEO=$!
# Disable internet to verify purely offline file rendering
adb shell svc wifi disable >/dev/null 2>&1; adb shell svc data disable >/dev/null 2>&1
go tema:oscuro 6
go mapa-archivo:/sdcard/Download/colombia.map 8
shot 0-dark-before-file
for z in 14 15 16 17; do go mapa-zoom:$z 25; shot dark-z$z; done
go mapa-diag 4; shot diag-dark; adb shell input keyevent 4; sleep 2
go tema:claro 6; go mapa-zoom:16 25; shot light-z16
go mapa-zoom:15 20; shot light-z15
# Movement sequence: 20 simulated positions (1/s) to verify pan tracking
kill $GEO 2>/dev/null
go tema:oscuro 6; go mapa-zoom:17 15
adb shell am start -n $ACT --es prueba mapa-mover >/dev/null
sleep 6; for i in 1 2 3 4; do shot move-$i; done
sleep 4
go ajustes:5 6; adb shell input swipe 600 500 600 100 400; sleep 2; adb shell input swipe 600 500 600 100 400; sleep 3; shot settings-map
adb shell input keyevent 4; sleep 2
go mapa-diag 4; shot diag-final
adb logcat -d | grep -iE "AndroidRuntime|FATAL|crux" | tail -40 > $OUT/logcat.txt
ls -l $OUT
