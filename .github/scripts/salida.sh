#!/bin/bash
# Tests "Disable Crux": Android must return to the stock launcher and Crux must not launch afterwards.
P=com.crux.launcher.debug
adb wait-for-device
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 3; done
sleep 10
API=$(adb shell getprop ro.build.version.sdk | tr -d '\r'); echo "API $API"
adb install -r beta.apk | tail -1
home_act() { adb shell "dumpsys activity activities" | grep -E "mResumedActivity|ResumedActivity:" | head -1; }
# Set Crux as Home launcher
if [ "$API" -ge 29 ]; then adb shell cmd role add-role-holder android.app.role.HOME $P 2>&1 | tail -1
elif [ "$API" -ge 24 ]; then adb shell cmd package set-home-activity $P/com.crux.launcher.Main; fi
adb shell am start -n $P/com.crux.launcher.Main --es prueba saltar >/dev/null; sleep 8
adb shell input keyevent 3; sleep 4
echo "Before  -> foreground: $(home_act)"
adb shell am start -n $P/com.crux.launcher.Main --es prueba desactivar >/dev/null; sleep 8
echo "After   -> foreground: $(home_act)"
adb shell input keyevent 3; sleep 4
echo "Home key -> foreground: $(home_act)"
echo "Disabled components:"; adb shell dumpsys package $P | grep -A6 -i "disabledComponents" | sed 's/^/   /'
echo "Manual launch attempt:"; adb shell am start -n $P/com.crux.launcher.Main 2>&1 | grep -iE "error|exception|does not exist|unable" | head -2 | sed 's/^/   /'
FRONT=$(home_act)
if echo "$FRONT" | grep -q "$P"; then echo "FAILED: Crux is still in the foreground"; exit 1; fi
echo "OK: Crux disabled and stock launcher restored"
