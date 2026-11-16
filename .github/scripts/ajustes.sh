#!/bin/bash
# Settings scroll check: toggling options while scrolled down should keep the scroll position
# without flickering or jumping back to top. Records MP4 videos in salida/.
PKG=com.crux.launcher.debug
ACT=$PKG/com.crux.launcher.Main
OUT=salida; mkdir -p $OUT
adb wait-for-device
for i in $(seq 1 100); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 3; done
sleep 15
adb shell input keyevent 82 || true
adb install -r -g beta.apk | tail -1
adb shell am start -n $ACT --es prueba saltar >/dev/null; sleep 20
go() { adb shell am start -n $ACT --es prueba "$1" >/dev/null; sleep "${2:-5}"; }
# Keep Spanish + dark theme because fixed tap coordinates below were calibrated for a 1024x600 scrolled page.
go idioma:es 6; go tema:oscuro 6
tap() { echo "tap $1 ($2,$3)"; adb shell input tap $2 $3; sleep 2; }
rec() { adb shell screenrecord --time-limit "$2" --bit-rate 6000000 /sdcard/$1.mp4 & RP=$!; sleep 2; }
fin() { wait $RP; adb pull /sdcard/$1.mp4 $OUT/$1.mp4 >/dev/null; echo "video $1"; }
down() { adb shell input swipe 640 480 640 ${1:-180} 500; sleep 2; }

go ajustes:2 6; down; down
rec appearance 24
tap "24 h" 955 517; tap "12 h" 902 517; tap "mph" 955 409; tap "km/h" 898 409; tap "Compact" 870 185; tap "Normal" 792 185
tap "Vehicle card" 958 118; tap "Vehicle card" 958 118
fin appearance
rec appearance2 16
tap "Blue accent" 857 300; tap "Red accent" 643 300; tap "Left" 941 58; tap "Right" 860 58; tap "Auto (time)" 849 517
fin appearance2

go ajustes:5 6; down; down
rec map 14
tap "High brightness" 958 154; tap "Low brightness" 844 154; tap "Medium brightness" 901 154
fin map

go ajustes:6 6; down; down
rec music 18
tap "Return to Bluetooth" 957 168; tap "Return to Bluetooth" 957 168; tap "Open app" 957 228; tap "Open app" 957 228; tap "4 s" 957 348; tap "2.5 s" 906 348
fin music

go ajustes:1 6
go demo-aceite 5; go ajustes:1 6; down; down
adb shell screencap -p /data/local/tmp/s.png && adb pull /data/local/tmp/s.png $OUT/vehicle.png >/dev/null
go ajustes:4 6; down; down
adb shell screencap -p /data/local/tmp/s.png && adb pull /data/local/tmp/s.png $OUT/shortcuts.png >/dev/null
go ajustes:3 6; down; down
adb shell screencap -p /data/local/tmp/s.png && adb pull /data/local/tmp/s.png $OUT/connectivity.png >/dev/null
adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime: (java|Caused|\tat com.crux)" | tail -30 > $OUT/logcat.txt
ls -l $OUT
