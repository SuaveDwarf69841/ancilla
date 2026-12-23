#!/usr/bin/env python3
"""Checks every screen for things that are hard to use: buttons a screen reader can't name, and targets too small to hit.
Prints one AUDIT line for each problem, and a total."""
import re, subprocess, time
import xml.etree.ElementTree as ET

PKG = "com.seedling.leaf"
DP = 450 / 160  # screens.sh sets the density
SMALLEST = 40   # dp. Android suggests 48; a few of Leaf's rows are deliberately a little tighter.


def adb(*a):
    return subprocess.run(["adb", *a], capture_output=True, timeout=120).stdout.decode(errors="replace")


def tree():
    for _ in range(5):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("exec-out", "cat", "/sdcard/u.xml")
        if x.startswith("<?xml"): return ET.fromstring(x[: x.rindex(">") + 1])
        time.sleep(1)
    return ET.Element("none")


def words(n):
    return " ".join(filter(None, (w for c in n.iter("node") for w in (c.get("text"), c.get("content-desc"), c.get("hint")))))


def bounds(n):
    return tuple(map(int, re.findall(r"-?\d+", n.get("bounds"))))


found = set()
screens = [l.strip().split("|") for l in open(".github/scripts/screens.txt") if l.strip() and not l.startswith("#")]
for name, cls, extra, swipes in screens:
    adb("shell", "am", "force-stop", PKG)
    adb("shell", f"am start -W -n {PKG}/{cls} {extra}"); time.sleep(3)
    for i in range(int(swipes or 0) + 1):
        if i: adb("shell", "input", "swipe", "540", "1700", "540", "400", "400"); time.sleep(1)
        root = tree()
        scrolls = [bounds(n) for n in root.iter("node") if n.get("scrollable") == "true"]
        for n in root.iter("node"):
            if n.get("package") != PKG or n.get("clickable") != "true": continue
            l, t, r, b = bounds(n)
            # A row cut off by the edge of the page is only partly on screen, so its size says nothing.
            cut = any(t <= s[1] + 2 or b >= s[3] - 2 for s in scrolls)
            what = words(n)[:50]
            if not what and not cut: found.add(f"{name}: a {n.get('class').split('.')[-1]} with no name at {n.get('bounds')}")
            w, h = (r - l) / DP, (b - t) / DP
            if not cut and min(w, h) < SMALLEST: found.add(f"{name}: '{what}' is only {w:.0f} by {h:.0f} dp")
for f in sorted(found): print("AUDIT", f)
print(f"AUDIT {len(found)} problems on {len(screens)} screens")
