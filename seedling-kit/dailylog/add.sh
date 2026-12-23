#!/usr/bin/env bash
# Puts Leaf's door into the Android project that Capacitor makes. Capacitor runs this by itself, through
# "capacitor:sync:after" in package.json, whenever it copies the page into that project.
set -euo pipefail
cd "$(dirname "$0")/.."
M=android/app/src/main
[ -f $M/AndroidManifest.xml ] || exit 0 # nothing made yet
cp seedling/SeedlingProvider.java seedling/SeedlingNative.java seedling/MainActivity.java $M/java/app/dailylog/tracker/
cp seedling/seedling.xml $M/res/values/seedling.xml
python3 seedling/patch_manifest.py
