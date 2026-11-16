#!/bin/bash
# Pushes each APK from ./apks to /sdcard/Download, opens it via Android's PackageInstaller
# (file:// and content://), and runs pm install to inspect any parsing or signing errors.
adb wait-for-device
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 3; done
sleep 10
adb shell input keyevent 82 || true
echo "API: $(adb shell getprop ro.build.version.sdk | tr -d '\r')"
# Enable unknown sources so PackageInstaller parses the APK rather than immediately blocking
adb shell settings put secure install_non_market_apps 1 || true
adb shell settings put global install_non_market_apps 1 || true

screen_text() {
  adb shell uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1
  adb shell cat /data/local/tmp/ui.xml 2>/dev/null | grep -o 'text="[^"]\+"' | sed 's/text=//' | tr '\n' ' '
  echo
}
open_uri() {
  adb logcat -c
  adb shell am start -a android.intent.action.VIEW -d "$1" -t application/vnd.android.package-archive
  sleep 8
  echo "   Screen: $(screen_text)"
  echo "   logcat:"; adb logcat -d | grep -iE "PackageInstaller|PackageParser|parse|StrictJar|JarVerifier" | tail -15 | sed 's/^/     /'
  adb shell input keyevent 4; sleep 1; adb shell input keyevent 3; sleep 2
}

for f in apks/*.apk; do
  n=$(basename "$f")
  echo "=================== $n ==================="
  adb push "$f" "/sdcard/Download/$n" >/dev/null
  echo "-- file:// (file manager style)"
  open_uri "file:///sdcard/Download/$n"
  echo "-- content:// (MediaStore)"
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/Download/$n" >/dev/null; sleep 4
  id=$(adb shell content query --uri content://media/external/file --projection _id --where "_data\ LIKE\ \'%$n\'" 2>/dev/null | grep -o '_id=[0-9]\+' | head -1 | cut -d= -f2)
  if [ -n "$id" ]; then open_uri "content://media/external/file/$id"; else echo "   (not found in MediaStore)"; fi
  echo "-- pm install from /sdcard/Download"
  adb shell pm install -r "/sdcard/Download/$n" 2>&1 | tail -2 | sed 's/^/   /'
  adb shell pm uninstall com.crux.launcher >/dev/null 2>&1
  adb shell pm uninstall com.crux.launcher.debug >/dev/null 2>&1
done
