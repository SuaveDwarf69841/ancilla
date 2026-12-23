#!/usr/bin/env python3
"""Shows a scroll break, photographs it, taps it, and checks the tap was noticed. Then tries "Turn off"."""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG, OUT, TONE = "com.seedling.leaf", sys.argv[1], sys.argv[2]


def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=120).stdout


def shot(name):
    with open(f"{OUT}/{TONE}-{name}.png", "wb") as f:
        subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=120)


def nodes():
    for _ in range(5):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("exec-out", "cat", "/sdcard/u.xml")
        if x.startswith("<?xml"):
            return [n.attrib for n in ET.fromstring(x[: x.rindex(">") + 1]).iter("node")]
        time.sleep(1)
    return []


def tap(words):
    seen = nodes()
    for n in seen:
        if words.lower() in n["text"].lower() or words.lower() in n["content-desc"].lower():
            l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
            adb("shell", "input", "tap", str((l + r) // 2), str((t + b) // 2)); time.sleep(4)
            return True
    print(f"BREAK: couldn't find '{words}' among", [n["text"] for n in seen if n["text"]])
    return False


def scroll():
    adb("shell", "input", "keyevent", "HOME")
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/.DemoActivity", "--ez", "scroll", "true"); time.sleep(6)
    adb("shell", "cmd", "statusbar", "expand-notifications"); time.sleep(3)


def record(words="scroll break"):
    lines = [l for l in adb("logcat", "-d", "-s", "LeafDemo").splitlines() if words in l]
    return lines[-1] if lines else "nothing logged"


adb("shell", "am", "force-stop", PKG)
scroll(); shot("scroll-break")
print("BREAK first:", record())
tap("scrolling for"); shot("scroll-break-opened")
print("BREAK opened:", [n["text"] for n in nodes() if n["text"]][:4])
scroll(); shot("scroll-break-again")
print("BREAK after the tap (the first should be taken=true):", record())
if not tap("Turn off"):
    tap("Expand"); tap("Turn off")
adb("shell", "cmd", "statusbar", "collapse"); time.sleep(1)
adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-W", "-n", f"{PKG}/com.ancilla.mind.MainActivity"); time.sleep(4)
for _ in range(6):
    found = [n for n in nodes() if n["content-desc"] == "Interrupt long scrolling"]
    if found: break
    adb("shell", "input", "swipe", "540", "1700", "540", "700", "400"); time.sleep(1)
print("BREAK switch after Turn off (should be false):", [n["checked"] for n in found])
shot("scroll-break-off")

# The real thing: a minute and a bit in one app, read back from the phone's own usage record.
adb("shell", "appops", "set", PKG, "GET_USAGE_STATS", "allow")
adb("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS"); time.sleep(65)
at = int(adb("shell", "date", "+%s")) * 1000 - 2000
adb("shell", "am", "start", "-W", "-n", f"{PKG}/.DemoActivity", "--el", "scrolledAt", str(at)); time.sleep(5)
print("BREAK real usage (should be 1 min, Settings counted):", record("scrolled for"))
adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-W", "-n", f"{PKG}/com.ancilla.mind.MainActivity"); time.sleep(4)
for _ in range(7): adb("shell", "input", "swipe", "540", "1700", "540", "700", "400"); time.sleep(0.6)
tap("Interrupt long scrolling"); shot("scroll-break-options")
for _ in range(3): adb("shell", "input", "swipe", "540", "1700", "540", "700", "400"); time.sleep(0.6)
tap("Which apps count"); shot("scroll-break-apps")
