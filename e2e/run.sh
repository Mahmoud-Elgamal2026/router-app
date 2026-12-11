#!/usr/bin/env bash
# Runs inside the emulator job: start the pretend router, install the app, drive it.
set -u
OUT="${1:-e2e-out}"
mkdir -p "$OUT"
sudo python3 e2e/mock_router.py 80 > "$OUT/mock_stdout.txt" 2>&1 &
sleep 2
curl -s -o /dev/null -w "mock router HTTP %{http_code}\n" http://127.0.0.1/
adb wait-for-device
adb root >/dev/null 2>&1; sleep 3; adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
# Let the emulator finish starting so system apps don't show "isn't responding" boxes over ours.
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ] && break; sleep 5; done
adb shell settings put global hide_error_dialogs 1
adb shell settings put global anr_show_background 0
adb shell input keyevent 82
sleep 90
adb install -r -g app/build/outputs/apk/release/app-release.apk || { echo "INSTALL FAILED"; exit 1; }
adb shell getprop ro.build.version.release
adb shell dumpsys package com.google.android.webview | grep -m1 versionName || true
# the emulator reaches the computer running it at 10.0.2.2
adb shell "ping -c1 -W2 10.0.2.2 >/dev/null 2>&1 && echo emulator-can-reach-host || echo ping-blocked"
python3 e2e/drive.py "$OUT"
code=$?
echo "drive exit $code"
exit 0
