#!/usr/bin/env bash
# Installs the debug build on the emulator, fills it with made-up data and runs the hands-free check.
# hands_free.sh <folder for pictures> <no|yes for dark>
set -u
OUT="$1"; mkdir -p "$OUT"; T=light; [ "$2" = yes ] && T=dark
PKG=com.seedling.leaf
adb root >/dev/null; sleep 3; adb wait-for-device
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell wm size 1080x2340; adb shell wm density 450
adb shell cmd uimode night "$2" >/dev/null
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb shell am start -W -n $PKG/.DemoActivity >/dev/null
for _ in $(seq 60); do adb logcat -d -s LeafDemo | grep -q seeded && break; sleep 2; done
python3 -u .github/scripts/hands_free.py "$OUT" "$T" 2>&1 | tee "$OUT/taps.txt"
exit 0
