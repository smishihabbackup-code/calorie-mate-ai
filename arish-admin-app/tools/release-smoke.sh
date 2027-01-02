#!/bin/sh
# Starts the shrunk release build on the connected emulator and checks that the sign-in screen appears.
set -e
adb install -r app/build/outputs/apk/release/app-release.apk
adb logcat -c
adb shell am start -W -n com.arishpublications.admin/com.arish.admin.MainActivity
for i in 1 2 3 4 5 6 7 8; do
  sleep 4
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || continue
  if adb shell cat /sdcard/ui.xml | grep -q 'Username'; then echo "Sign-in screen shown"; exit 0; fi
done
adb logcat -d -b crash | tail -50
adb shell cat /sdcard/ui.xml | head -c 3000
exit 1
