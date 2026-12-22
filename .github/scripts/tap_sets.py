#!/usr/bin/env python3
"""Opens the set-logging sheet, adds a rep, saves, and says whether the Training screen shows it."""
import re, subprocess, time
import xml.etree.ElementTree as ET

PKG = "com.seedling.leaf"


def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=120).stdout


def nodes():
    for _ in range(5):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("exec-out", "cat", "/sdcard/u.xml")
        if x.startswith("<?xml"):
            return [n.attrib for n in ET.fromstring(x[: x.rindex(">") + 1]).iter("node")]
        time.sleep(1)
    return []


def tap(label):
    for n in nodes():
        if label in (n["text"], n["content-desc"]):
            l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
            adb("shell", "input", "tap", str((l + r) // 2), str((t + b) // 2)); time.sleep(1.5)
            return
    raise SystemExit(f"SETS: couldn't find {label}")


adb("shell", "am", "force-stop", PKG)
adb("shell", "am", "start", "-W", "-n", f"{PKG}/com.ancilla.body.TrainingActivity", "--es", "log", "legs"); time.sleep(4)
tap("More in set 1"); tap("Save"); time.sleep(1)
for _ in range(4):
    found = [n["text"] for n in nodes() if n["text"].startswith("Done today: reverse lunges")]
    if found: break
    adb("shell", "input", "swipe", "540", "1500", "540", "900", "400"); time.sleep(1)
print("SETS:", found or "the saved sets are not on screen")
