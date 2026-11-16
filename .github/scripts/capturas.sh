#!/bin/bash
# Promo & store screenshots: Crux Beta at 2x resolution (2048x1200 = 1024x600 x2),
# Spanish and English, light and dark themes, sample city (Medellin), and demo track.
PKG=com.crux.launcher.debug
ACT=$PKG/com.crux.launcher.Main
OUT=capturas; mkdir -p $OUT
adb wait-for-device
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 3; done
sleep 10
adb shell input keyevent 82 || true
adb shell wm size 2048x1200; adb shell wm density 320; sleep 5
adb install -r -g beta.apk | tail -1
adb shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION >/dev/null 2>&1 || true
# Fixed GPS in Medellin so the map renders live position
( while true; do adb emu geo fix -75.5680 6.2442 >/dev/null 2>&1; adb emu geo fix -75.5680 6.2442 1495 8 26 >/dev/null 2>&1; sleep 2; done ) &
GEO=$!
shot() { adb shell screencap -p /data/local/tmp/s.png && adb pull /data/local/tmp/s.png "$OUT/$1.png" >/dev/null; echo "shot $1"; }
go() { adb shell am start -n $ACT --es prueba "$1" >/dev/null; sleep "${2:-5}"; }
prep() { go pista-demo 3; }   # re-populate demo track after layout changes
adb shell am start -n $ACT --es prueba saltar >/dev/null; sleep 15
go demo-aceite 6
if [ "$MODE" = promo ] || [ "$MODE" = promo-v ]; then
  # Promo screenshots with sample driver/vehicle, offline Medellin map, and hybrid speedometer
  kill $GEO 2>/dev/null
  ( while true; do adb emu geo fix -75.5680 6.2442 1495 8 34 >/dev/null 2>&1; sleep 2; done ) &
  GEO=$!
  setprefs() {
    adb shell am force-stop $PKG; sleep 2
    adb shell "run-as $PKG cat shared_prefs/launcher.xml" > p.xml
    python3 - <<'PY'
import re
s=open('p.xml',encoding='utf-8').read()
for k,v in [('user_name','Alex'),('car_name','Kia Picanto'),('car_tag','GT Line')]:
    s=re.sub(r'\s*<string name="%s">[^<]*</string>'%k,'',s)
    s=s.replace('</map>','    <string name="%s">%s</string>\n</map>'%(k,v))
open('p.xml','w',encoding='utf-8').write(s)
PY
    adb push p.xml /data/local/tmp/p.xml >/dev/null; adb shell chmod 644 /data/local/tmp/p.xml
    adb shell "run-as $PKG cp /data/local/tmp/p.xml shared_prefs/launcher.xml"
    adb shell am start -n $ACT >/dev/null; sleep 8
  }
  if [ -s colombia.map ]; then
    adb shell mkdir -p /sdcard/Download
    adb push colombia.map /sdcard/Download/colombia.map | tail -1
    go mapa-archivo:/sdcard/Download/colombia.map 8
  fi
  go idioma:en 8; go unidad:kmh 4; go tema:oscuro 6; go diseno:base 5; go diseno:velo-2 5
  go demo-aceite 4; go demo-mant 4
  setprefs
  down() { adb shell input swipe 1300 1000 1300 250 500; sleep 2; }
  # Landscape (2048x1200 = 1024x600 x2)
  if [ "$MODE" = promo ]; then
  prep; sleep 30; shot p01-home-dark
  go tema:claro 6; prep; sleep 20; shot p02-home-light
  go tema:oscuro 6; go ajustes:2 6; shot p03-maintenance
  go menu-mant 4; shot p04-maintenance-menu; adb shell input keyevent 4; sleep 2
  adb shell input keyevent 4; sleep 2
  go mapa-lista:south-america/ 14; shot p05-download-map; adb shell input keyevent 4; sleep 2; adb shell input keyevent 4; sleep 2
  go ajustes:9 6; down; down; sleep 2; shot p06-settings-system; adb shell input keyevent 4; sleep 2
  go copia-guardar 6; shot p07-backup-save; adb shell input keyevent 4; sleep 2
  go diag-reproductor 5; shot p08-diagnostics; adb shell input keyevent 4; sleep 2
  go ajustes:1 6; shot p09-settings-vehicle; adb shell input keyevent 4; sleep 2
  go inicio 4; go diseno:velomapa 6; prep; sleep 15; shot p10-speedometer-on-map; go diseno:base 4; go diseno:velo-2 4
  fi
  # Portrait (1080x1920)
  adb shell wm size 1080x1920; adb shell wm density 160; sleep 10
  go inicio 6; prep; sleep 30; shot v01-portrait-dark
  go tema:claro 6; prep; sleep 20; shot v02-portrait-light
  go tema:oscuro 6; go diseno:sinreproductor 6; sleep 15; shot v03-portrait-floating-vehicle
  go diseno:base 4; go diseno:velo-2 4; go ajustes:2 6; shot v04-portrait-settings; adb shell input keyevent 4; sleep 2
  adb shell wm size 2048x1200; adb shell wm density 320; sleep 5
  kill $GEO 2>/dev/null
  ls -l $OUT
  exit 0
fi
if [ "$MODE" = project ]; then
  # Project docs/website images: one per feature, alternating light and dark
  if [ -s colombia.map ]; then
    adb shell mkdir -p /sdcard/Download
    adb push colombia.map /sdcard/Download/colombia.map | tail -1
    go mapa-archivo:/sdcard/Download/colombia.map 8
  fi
  down() { adb shell input swipe 1300 1000 1300 250 500; sleep 2; }
  for L in es en; do
    go idioma:$L 8
    if [ $L = es ]; then go unidad:kmh 4; else go unidad:auto 4; fi
    go tema:oscuro 6; go diseno:base 6; prep; sleep 30; shot $L-1-dark-home
    go tema:claro 6; go diseno:compacta 4; go diseno:plegar 6; prep; sleep 20; shot $L-2-light-map
    go tema:oscuro 6; go diseno:base 4; go diseno:izq 4; go diseno:sinauto 4; go diseno:lateral 6; prep; sleep 20; shot $L-3-dark-sidebar
    go tema:claro 6; go diseno:base 4; go diseno:izq 6; prep; sleep 20; shot $L-4-light-left
    go diseno:base 6; go tema:oscuro 6; go ajustes:5 6; down; down; down; sleep 2; shot $L-5-dark-settings-map
    go mapa-lista:south-america/ 14; shot $L-6-dark-download
    adb shell input keyevent 4; sleep 2; adb shell input keyevent 4; sleep 2
    go tema:claro 6; go ajustes:2 6; down; sleep 2; shot $L-7-light-settings-layout
    adb shell input keyevent 4; sleep 2
  done
  kill $GEO 2>/dev/null
  ls -l $OUT
  exit 0
fi
for L in es en; do
  go idioma:$L 8
  if [ $L = es ]; then go unidad:kmh 4; else go unidad:auto 4; fi
  go tema:oscuro 6; go diseno:base 6; prep; sleep 20; shot $L-dark-normal
  go diseno:izq 4; go diseno:sinauto 4; go diseno:lateral 6; prep; shot $L-dark-sidebar-left
  go diseno:der 6; prep; shot $L-dark-sidebar-right
  go tema:claro 6; prep; shot $L-light-sidebar-right
  go diseno:izq 6; prep; shot $L-light-sidebar-left
  go diseno:base 4; go diseno:compacta 4; go diseno:plegar 6; prep; shot $L-light-compact-collapsed
  go diseno:base 4; go diseno:izq 6; prep; shot $L-light-normal-left
  go diseno:base 4; go diseno:sinauto 4; go diseno:compacta 6; prep; shot $L-light-novehicle-compact
  go tema:oscuro 6; prep; shot $L-dark-novehicle-compact
  go diseno:base 4; go diseno:izq 4; go diseno:compacta 6; prep; shot $L-dark-compact-left
  go diseno:base 6; go ajustes:2 6; adb shell input swipe 1300 900 1300 400 600; sleep 3; shot $L-dark-settings-layout
  adb shell input keyevent 4; sleep 2
  go tema:claro 6; go ajustes:2 6; adb shell input swipe 1300 900 1300 400 600; sleep 3; shot $L-light-settings-layout
  adb shell input keyevent 4; sleep 2
  go tema:oscuro 4
done
kill $GEO 2>/dev/null
ls -l $OUT
