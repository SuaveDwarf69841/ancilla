#!/usr/bin/env bash
# Installs the debug build on the emulator, fills it with made-up data and photographs each screen.
# .github/scripts/screens.txt lists the screens: name|activity|extra am-start arguments|number of swipes
# PART=pictures photographs and audits; PART=taps uses Leaf the way a person would. Neither set: both.
set -u
part() { [ "${PART:-$1}" = "$1" ]; }
OUT="${1:-shots}"; mkdir -p "$OUT"
PKG=com.seedling.leaf
adb root >/dev/null; sleep 3; adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put secure immersive_mode_confirmations confirmed
# On a busy runner the emulator's own launcher can stall, and Android's notice about it then covers Leaf in every
# picture and tap. A crash or stall in Leaf itself still shows: the taps fail, and it is in log.txt.
adb shell settings put global hide_error_dialogs 1
adb shell wm size 1080x2340; adb shell wm density 450
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb logcat -c
shot() { adb exec-out screencap -p </dev/null > "$OUT/$1.png"; }
adb shell pm clear $PKG >/dev/null
for P in RECORD_AUDIO CAMERA POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$P; done
adb shell am start -W -n $PKG/com.ancilla.core.MainActivity >/dev/null; sleep 6; shot 00-first-run
if part pictures; then
# Awake but with nothing in it yet: what someone sees on their first day.
FT=light; [ "${MODES:-no}" = yes ] && FT=dark
adb shell cmd uimode night "${MODES:-no}" >/dev/null 2>&1
adb shell am start -W -n $PKG/.DemoActivity --ez fresh true >/dev/null; sleep 8
grep -E "^(today|talk|life|leaf|body|training|mind|learn|learned|library|memory|goals|people|skills|growth|seen|lists|journal)\|" .github/scripts/screens.txt | while IFS='|' read -r NAME CLS EXTRA _; do
  adb shell am force-stop $PKG </dev/null
  adb shell "am start -W -n $PKG/$CLS $EXTRA" </dev/null >/dev/null; sleep 4
  shot "$FT-new-$NAME"
done
fi
adb shell pm clear $PKG >/dev/null
for P in RECORD_AUDIO CAMERA POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$P; done
adb logcat -c
adb shell am start -W -n $PKG/.DemoActivity >/dev/null
for _ in $(seq 60); do adb logcat -d -s LeafDemo | grep -q seeded && break; sleep 2; done
for MODE in ${MODES:-no yes}; do
  adb shell cmd uimode night "$MODE" >/dev/null
  T=light; [ "$MODE" = yes ] && T=dark
  part pictures && while IFS='|' read -r NAME CLS EXTRA SWIPES; do
    [ -z "$NAME" ] && continue; case "$NAME" in \#*) continue;; esac
    adb shell am force-stop $PKG </dev/null
    adb shell "am start -W -n $PKG/$CLS $EXTRA" </dev/null >/dev/null; sleep 4
    shot "$T-$NAME"
    for i in $(seq 1 "${SWIPES:-0}"); do adb shell input swipe 540 1700 540 400 400 </dev/null; sleep 1.5; shot "$T-$NAME-$i"; done
  done < .github/scripts/screens.txt
done
part taps && python3 .github/scripts/tap_through.py "$OUT" "$T" | tee "$OUT/taps.txt"
if part pictures; then
python3 .github/scripts/audit.py | tee "$OUT/audit.txt"
# The same key screens for someone who uses large text.
adb shell settings put system font_scale 1.3
grep -E "^(today|talk|life|body|mind|learn|lesson|practise|learned|goals|people|decide|rhythm|actions|widget|training|log-sets|growth|backup|lists|find|steps|journal)\|" .github/scripts/screens.txt | while IFS='|' read -r NAME CLS EXTRA _; do
  adb shell am force-stop $PKG </dev/null
  adb shell "am start -W -n $PKG/$CLS $EXTRA" </dev/null >/dev/null; sleep 4
  shot "$T-big-$NAME"
done
adb shell settings put system font_scale 1.0
python3 .github/scripts/scroll_break.py "$OUT" "$T" || true
# Today is laid out differently in the morning and at night.
adb shell settings put global auto_time 0
for AT in 0800 2030; do
  adb shell am force-stop $PKG; adb shell date "$(date +%m%d)$AT" >/dev/null
  adb shell am start -W -n $PKG/com.ancilla.core.MainActivity >/dev/null; sleep 5; shot "$T-at$AT"
  adb shell input swipe 540 1700 540 400 400; sleep 1.5; shot "$T-at$AT-1"
done
adb shell am start -W -a android.settings.APPLICATION_DETAILS_SETTINGS -d package:$PKG >/dev/null; sleep 3; shot "${T:-light}-icon"
fi
adb logcat -d | grep -E "LeafDemo|AndroidRuntime|FATAL|E Seed|W Seed|ANR in com.seedling" | tail -80 > "$OUT/log.txt"
cat "$OUT/taps.txt" "$OUT/audit.txt" 2>/dev/null >> "$OUT/log.txt"
exit 0
