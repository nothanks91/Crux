#!/bin/bash
set -euo pipefail

APK="${1:-$(ls app/build/outputs/apk/debug/*.apk | head -n 1)}"
PKG="com.crux.launcher.debug"
ACT="$PKG/com.crux.launcher.Main"
TMP_PNG="/tmp/crux_shot.png"

adb wait-for-device
for i in $(seq 1 60); do
  [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break
  sleep 3
done
sleep 10
adb shell input keyevent 82 || true
adb shell wm size 2048x1200
adb shell wm density 320
sleep 5

adb install -r -g "$APK" | tail -1
adb shell pm grant "$PKG" android.permission.ACCESS_FINE_LOCATION >/dev/null 2>&1 || true
adb shell pm grant "$PKG" android.permission.ACCESS_COARSE_LOCATION >/dev/null 2>&1 || true

# Fixed GPS in Medellin (matches offline colombia.map)
( while true; do
    adb emu geo fix -75.5680 6.2442 1495 8 34 >/dev/null 2>&1 || true
    sleep 2
  done ) &
GEO=$!
trap 'kill $GEO 2>/dev/null || true' EXIT

go() {
  adb shell am start -n "$ACT" --es prueba "$1" >/dev/null
  sleep "${2:-4}"
}

prep() {
  go "pista-demo:Night_Drive" 3
}

shot_raw() {
  adb shell screencap -p /data/local/tmp/s.png
  adb pull /data/local/tmp/s.png "$TMP_PNG" >/dev/null
}

shot_webp() {
  shot_raw
  cwebp -quiet -q 85 -resize 1536 900 "$TMP_PNG" -o "$1.webp"
  echo "Captured $1.webp"
}

# Dismiss welcome wizard & seed clean demo profile
adb shell am start -n "$ACT" --es prueba saltar >/dev/null
sleep 12
go "demo-aceite" 3
go "demo-mant" 3

adb shell am force-stop "$PKG"
sleep 2
adb shell "run-as $PKG cat shared_prefs/launcher.xml" > /tmp/p.xml
python3 - <<'PY'
import re
s = open('/tmp/p.xml', encoding='utf-8').read()
for k, v in [('user_name', 'Alex'), ('car_name', 'My Car'), ('car_tag', 'GT LINE')]:
    s = re.sub(r'\s*<string name="%s">[^<]*</string>' % k, '', s)
    s = s.replace('</map>', '    <string name="%s">%s</string>\n</map>' % (k, v))
open('/tmp/p.xml', 'w', encoding='utf-8').write(s)
PY
adb push /tmp/p.xml /data/local/tmp/p.xml >/dev/null
adb shell chmod 644 /data/local/tmp/p.xml
adb shell "run-as $PKG cp /data/local/tmp/p.xml shared_prefs/launcher.xml"
adb shell am start -n "$ACT" >/dev/null
sleep 8

if [ -s colombia.map ]; then
  adb shell mkdir -p /sdcard/Download
  adb push colombia.map /sdcard/Download/colombia.map | tail -1
  go "mapa-archivo:/sdcard/Download/colombia.map" 8
fi

go "diseno:base" 4
go "diseno:velo-2" 4

for L in en es pt; do
  go "idioma:$L" 6
  if [ "$L" = "en" ]; then go "unidad:auto" 3; else go "unidad:kmh" 3; fi

  # 1. All 8 showcase themes x (dark, light)
  for TH in clasico aurora cobalto faro carbono cards cockpit mirage; do
    if [ "$TH" = "clasico" ]; then
      go "tema-premium:" 3
    else
      go "tema-premium:$TH" 3
    fi

    go "tema:oscuro" 4
    prep
    sleep 4
    shot_webp "site/img/tema-${TH}-oscuro-${L}"
    if [ "$L" = "en" ] && [ "$TH" = "clasico" ]; then
      cp "site/img/tema-clasico-oscuro-en.webp" "site/img/inicio-oscuro.webp"
    fi

    go "tema:claro" 4
    prep
    sleep 4
    shot_webp "site/img/tema-${TH}-claro-${L}"
  done

  # 2. Guided navigation (Classic dark) + Aurora map-only guided nav
  go "tema-premium:" 3
  go "tema:oscuro" 4
  go "nav-ir:6.2690,-75.5656,Parque_Explora" 8
  prep
  sleep 4
  shot_webp "site/img/nav-guiada-${L}"

  go "tema-premium:aurora" 4
  go "solo-mapa:1" 4
  sleep 4
  shot_webp "site/img/nav-solomapa-${L}"

  go "solo-mapa:0" 2
  go "nav-salir" 2

  # 3. OBD-II simulated panel (over Aurora dark) + Scanner guide (with Crux sidebar)
  go "tema-premium:aurora" 3
  go "tema:oscuro" 3
  go "obd-demo" 3
  go "obd-panel" 5
  shot_webp "site/img/obd-panel-${L}"
  adb shell input keyevent 4; sleep 2

  go "obd-ajustes:obd_guide" 5
  shot_webp "site/img/obd-guia-${L}"
  adb shell input keyevent 4; sleep 2
  adb shell input keyevent 4; sleep 2
  go "obd-off" 2

  # 4. Fastlane store screenshots (en-US and es-ES)
  if [ "$L" = "en" ] || [ "$L" = "es" ]; then
    if [ "$L" = "en" ]; then FDIR="fastlane/metadata/android/en-US/images/phoneScreenshots"; else FDIR="fastlane/metadata/android/es-ES/images/phoneScreenshots"; fi
    mkdir -p "$FDIR"
    dwebp "site/img/tema-clasico-oscuro-${L}.webp" -o "$FDIR/1.png" >/dev/null
    dwebp "site/img/tema-mirage-oscuro-${L}.webp" -o "$FDIR/2.png" >/dev/null
    dwebp "site/img/tema-cockpit-oscuro-${L}.webp" -o "$FDIR/3.png" >/dev/null
    dwebp "site/img/nav-guiada-${L}.webp" -o "$FDIR/4.png" >/dev/null
    dwebp "site/img/obd-panel-${L}.webp" -o "$FDIR/5.png" >/dev/null
    dwebp "site/img/tema-aurora-claro-${L}.webp" -o "$FDIR/6.png" >/dev/null
    echo "Updated Fastlane screenshots in $FDIR"
  fi
done
