#!/usr/bin/env python3
"""Proves that the new Leaf installs over the published one and keeps its data.

Installs the published APK on the emulator, wakes Leaf, saves a goal and a memory through the
real screens, installs the new APK over it, and looks for both again.
Usage: update_check.py old.apk new.apk
"""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET

OLD, NEW = sys.argv[1:3]
PKG = "com.seedling.leaf"
GOAL, MEMORY = "Updatecheckgoal", "Updatecheckmemory"
MAIN, GUIDE, MEM = "com.ancilla.core.MainActivity", "com.ancilla.core.GuideActivity", "com.ancilla.memory.MainActivity"


def adb(*a, check=True):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=180)
    if check and r.returncode:
        sys.exit(f"FAILED: adb {' '.join(a)}\n{r.stdout}{r.stderr}")
    return r.stdout + r.stderr


def nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/u.xml", check=False)
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml", check=False)
        x = adb("exec-out", "cat", "/sdcard/u.xml", check=False)
        if x.startswith("<?xml"):
            return [n.attrib for n in ET.fromstring(x[: x.rindex(">") + 1]).iter("node")]
        time.sleep(2)
    return []


def words(ns):
    return [t for n in ns for t in (n["text"], n["content-desc"]) if t]


def find(pattern, field=False, swipes=8):
    """The first matching node, scrolling down the page to look for it."""
    for i in range(swipes + 1):
        for n in nodes():
            if (n["class"].endswith("EditText")) == field and re.search(pattern, n["text"] + "\n" + n["content-desc"], re.I | re.M):
                l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
                if b - t > 8:
                    return (l + r) // 2, (t + b) // 2
        if i < swipes:
            adb("shell", "input", "swipe", "540", "1500", "540", "700", "400"); time.sleep(1)
    return None


def tap(pattern, field=False, need=True):
    at = find(pattern, field)
    if at is None:
        if need:
            sys.exit(f"FAILED: couldn't find '{pattern}'. On screen: {words(nodes())}")
        return False
    adb("shell", "input", "tap", str(at[0]), str(at[1])); time.sleep(1.5)
    return True


def show(activity):
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/{activity}"); time.sleep(6)


def version():
    return int(re.search(r"versionCode=(\d+)", adb("shell", "dumpsys", "package", PKG)).group(1))


def save(activity, hint, text, button):
    """Types something in, saves it, and waits until Leaf lists it: stopping Leaf sooner could cut the saving short."""
    show(activity)
    tap(hint, field=True)
    adb("shell", "input", "text", text)
    adb("shell", "input", "keyevent", "111"); time.sleep(1.5)  # closes the keyboard
    tap(button)
    started = time.time()
    while not find(text, swipes=3):
        if time.time() - started > 60:
            sys.exit(f"FAILED: '{text}' was never saved in the old version. On screen: {words(nodes())}")
    print(f"'{text}' was listed within {time.time() - started:.0f} s of tapping {button}.")


def crashed():
    log = adb("logcat", "-d", "-s", "AndroidRuntime:E")
    return log if "FATAL EXCEPTION" in log and PKG in log else ""


adb("root"); time.sleep(3); adb("wait-for-device")
adb("shell", "wm", "size", "1080x2340"); adb("shell", "wm", "density", "450")  # the swipes below assume a phone-sized screen
adb("uninstall", PKG, check=False)
adb("install", OLD)
for p in ("POST_NOTIFICATIONS", "RECORD_AUDIO", "CAMERA"):
    adb("shell", "pm", "grant", PKG, f"android.permission.{p}", check=False)
before = version()
show(MAIN); tap(r"^(Start|Wake) Leaf$"); time.sleep(6)
save(GUIDE, r"faceted stone", GOAL, r"^(Add goal|Just add it)$")
save(MEM, r"worth (remembering|keeping)", MEMORY, r"^Remember$")
show(GUIDE)
if not find(GOAL): sys.exit(f"FAILED: the goal wasn't saved in the old version. On screen: {words(nodes())}")
print(f"Version {before} is set up with a goal and a memory.")

adb("logcat", "-c")
print("Installing over it:", adb("install", "-r", NEW).strip())
after = version()
if after <= before: sys.exit(f"FAILED: version went from {before} to {after}")
info = adb("shell", "dumpsys", "package", PKG)
if re.search(r"android\.permission\.INTERNET\b", info): sys.exit("FAILED: the new Leaf asks for the internet permission")

problems = []
show(MAIN)
home = words(nodes())
print("Home:", home[:14])
if not home: problems.append("the home screen is empty")
if any(re.fullmatch(r"(Start|Wake) Leaf", w) for w in home): problems.append("Leaf forgot it was awake")
show(GUIDE)
if not find(GOAL): problems.append(f"the goal is gone; on screen: {words(nodes())}")
show(MEM)
if not find(MEMORY, swipes=10): problems.append(f"the memory is gone; on screen: {words(nodes())}")
if crashed(): problems.append("it crashed:\n" + crashed()[:3000])
if problems:
    print("What the databases said:\n" + "\n".join(l for l in adb("logcat", "-d").splitlines() if re.search("sqlcipher|SQLite|DatabaseErrorHandler", l))[-3000:])
    sys.exit("FAILED: " + "; ".join(problems))
print(f"Updated from {before} to {after}: still awake, goal and memory kept, no crash, no internet permission.")
