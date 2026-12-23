#!/usr/bin/env python3
"""Proves that a backup saved from Leaf's own screens can be restored, and that nothing goes wrong when it can't.

Uses the debug build with made-up data and Android's real file picker. Needs sqlcipher3 (pip install sqlcipher3-binary).
Usage: backup_check.py app-debug.apk
"""
import json, os, re, shutil, subprocess, sys, tempfile, time, zipfile
import xml.etree.ElementTree as ET
import sqlcipher3

APK = sys.argv[1]
PKG = "com.seedling.leaf"
MAIN, GUIDE, MEM, SETTINGS = (f"com.ancilla.{x}" for x in ("core.MainActivity", "core.GuideActivity", "memory.MainActivity", "core.SettingsActivity"))
GOAL, LATER, MEMORY, PW = "faceted stone", "Laterthing", "Backupmemory", "opal-pass-42"
TMP = tempfile.mkdtemp()


def adb(*a, check=True):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=180)
    if check and r.returncode:
        fail(f"adb {' '.join(a)}\n{r.stdout}{r.stderr}")
    return r.stdout + r.stderr


def nodes():
    for _ in range(6):
        adb("shell", "rm", "-f", "/sdcard/u.xml", check=False)
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml", check=False)
        x = adb("exec-out", "cat", "/sdcard/u.xml", check=False)
        if x.startswith("<?xml"):
            return [n.attrib for n in ET.fromstring(x[: x.rindex(">") + 1]).iter("node")]
        time.sleep(1)
    return []


def words(): return [t for n in nodes() for t in (n["text"], n["content-desc"]) if t]


def fail(why):
    log = subprocess.run(["adb", "logcat", "-d", "-s", "AndroidRuntime:E", "SQLiteDatabase:E", "SQLiteLog:E"], capture_output=True, text=True).stdout
    sys.exit(f"FAILED: {why}\nOn screen: {words() if 'adb' not in why else ''}\n{log[-5000:]}")


def find(pattern, field=False, secs=15, swipes=0):
    """The first match. Waits for the screen to settle, then scrolls down [swipes] times to look for it."""
    start = time.time(); end = start + secs
    while True:
        for n in nodes():
            if n["class"].endswith("EditText") == field and re.search(pattern, n["text"] + "\n" + n["content-desc"], re.I | re.M):
                l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
                if b - t > 8: return (l + r) // 2, (t + b) // 2
        if swipes > 0 and time.time() > start + 4:
            swipes -= 1; adb("shell", "input", "swipe", "540", "1500", "540", "700", "400"); time.sleep(1)
        elif time.time() > end: return None
        else: time.sleep(1)


def tap(pattern, field=False, secs=15, swipes=0):
    at = find(pattern, field, secs, swipes) or fail(f"couldn't find '{pattern}'")
    adb("shell", "input", "tap", str(at[0]), str(at[1])); time.sleep(1)


def write(pattern, text):
    tap(pattern, field=True, swipes=6); adb("shell", "input", "text", text); time.sleep(0.5)
    # Back closes the keyboard, but without one it would close the sheet.
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method"): adb("shell", "input", "keyevent", "4"); time.sleep(1)


def expect(pattern, secs=60): find(pattern, secs=secs) or fail(f"expected '{pattern}'")


def show(activity, *extra):
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/{activity}", *extra); time.sleep(3)


def backup_page(): show(SETTINGS, "--es", "section", "backup")


def has(activity, text, there=True):
    show(activity)
    if bool(find(text, secs=5 if there else 0, swipes=6)) != there: fail(f"'{text}' should {'' if there else 'not '}be there")


def no_crash():
    log = adb("logcat", "-d", "-s", "AndroidRuntime:E")
    if "FATAL EXCEPTION" in log and PKG in log: fail("it crashed")


def choose(password=PW):
    tap(r"^Choose a backup file$")
    tap(r"^leaf-backup-.*zip$")  # Android's file picker
    write(r"^Password$", password)
    tap(r"^Check the backup$")


def put(path): adb("push", path, SAVED)


def remake(change, meta=None):
    """A copy of the good backup with every database changed by [change]."""
    d = tempfile.mkdtemp(dir=TMP); out = os.path.join(d, "new.zip")
    with zipfile.ZipFile(GOOD) as z, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as n:
        for e in z.infolist():
            data = z.read(e)
            if e.filename.startswith("db/"):
                f = os.path.join(d, e.filename[3:]); open(f, "wb").write(data)
                c = sqlcipher3.connect(f); c.execute(f"PRAGMA key='{PW}'"); change(c); c.commit(); c.close()
                data = open(f, "rb").read()
            elif meta: data = json.dumps(meta(json.loads(data))).encode()
            n.writestr(e.filename, data)
    return out


def step(s): print(f"[{time.time() - T0:4.0f}s] {s}", flush=True)


T0 = time.time()
adb("root"); time.sleep(3); adb("wait-for-device")
adb("shell", "wm", "size", "1080x2340"); adb("shell", "wm", "density", "450")
for s in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"): adb("shell", "settings", "put", "global", s, "0")
adb("uninstall", PKG, check=False); adb("install", "-g", APK)
adb("shell", "rm -f /sdcard/Download/leaf-backup-*")

show(".DemoActivity")
for _ in range(60):
    if "seeded" in adb("logcat", "-d", "-s", "LeafDemo"): break
    time.sleep(2)
show(MEM); write(r"worth (remembering|keeping)", MEMORY); tap(r"^Remember$", swipes=3); time.sleep(2)
has(GUIDE, GOAL); has(MEM, MEMORY)
adb("logcat", "-c")

backup_page(); tap(r"^Save a backup$")
if not find(r"^Choose a password$", secs=3):  # the heading has the same words as the button below it
    at = [n for n in nodes() if n["text"] == "Save a backup" and n["class"].endswith("Button")]
    l, t, r, b = map(int, re.findall(r"\d+", at[0]["bounds"])); adb("shell", "input", "tap", str((l + r) // 2), str((t + b) // 2))
write(r"8 characters or more", PW); write(r"The same again", PW); tap(r"^Continue$")
tap(r"^Save$"); expect(r"^Backup saved$"); tap(r"^OK$")
expect(r"Last saved just now|Last saved \d min ago")
SAVED = adb("shell", "ls /sdcard/Download/leaf-backup-*").strip()
GOOD = os.path.join(TMP, "good.zip"); adb("pull", SAVED, GOOD)
with zipfile.ZipFile(GOOD) as z: names = [n for n in z.namelist() if n.startswith("db/")]
raw = open(GOOD, "rb").read()
if GOAL.encode() in raw or MEMORY.encode() in raw: fail("the backup can be read without the password")
versions = {}
remake(lambda c: versions.setdefault(len(versions), c.execute("PRAGMA user_version").fetchone()[0]))
if len(names) < 10 or 0 in versions.values(): fail(f"databases {names}, versions {versions}")
step(f"Saved {len(names)} databases, all locked with the password, all with their version.")

show(GUIDE); write(r"faceted stone", LATER); tap(r"^(Add goal|Just add it)$", swipes=3); has(GUIDE, LATER)

backup_page(); choose("wrong-pass-99"); expect(r"password doesn't open"); tap(r"^OK$")
half = os.path.join(TMP, "half.zip"); open(half, "wb").write(raw[: len(raw) // 2]); put(half)
choose(); expect(r"damaged or incomplete"); tap(r"^OK$")
flip = bytearray(raw); flip[len(raw) // 2] ^= 255; open(half, "wb").write(flip); put(half)
choose(); expect(r"damaged or incomplete"); tap(r"^OK$")
open(half, "w").write("just some text"); put(half)
choose(); expect(r"isn't a Leaf backup"); tap(r"^OK$")
put(remake(lambda c: c.execute("PRAGMA user_version=99")))
choose(); expect(r"newer Leaf"); tap(r"^OK$")
put(GOOD); choose(); expect(r"Replace everything Leaf knows"); tap(r"^Cancel$")
has(GUIDE, LATER); has(MEM, MEMORY); no_crash()
step("A wrong password, a cut-off, altered, unrelated or newer file, and Cancel all changed nothing.")

backup_page(); choose(); tap(r"^Replace$", secs=60); expect(r"^Your backup is restored$", secs=90); tap(r"^OK$")
has(GUIDE, GOAL); has(GUIDE, LATER, there=False); has(MEM, MEMORY); no_crash()
step("Restored: what was saved is back, what came later is gone.")

adb("shell", "run-as", PKG, "sh", "-c", "'mkdir -p files/restore-ready && echo broken > files/restore-ready/mind.db && cp databases/body.db files/restore-ready/memory.db'")
backup_page(); expect(r"^The restore didn't finish$"); tap(r"^OK$")
has(GUIDE, GOAL); has(MEM, MEMORY); no_crash()
left = adb("shell", "run-as", PKG, "ls", "files")
if "restore-" in left: fail(f"left behind: {left}")
step("Restored data that won't open was put back by itself.")

adb("uninstall", PKG); adb("install", "-g", APK); adb("logcat", "-c")
show(MAIN); tap(r"^Restore from a backup$", swipes=3)
choose(); tap(r"^Replace$", secs=60); expect(r"^Your backup is restored$", secs=90); tap(r"^OK$")
has(GUIDE, GOAL); has(MEM, MEMORY); no_crash()
if PKG not in adb("shell", "dumpsys", "jobscheduler"): fail("Leaf's background turn isn't scheduled")
step("Removed Leaf, installed it again and restored everything on the first-day screen.")

put(remake(lambda c: c.execute("PRAGMA user_version=0"), lambda m: {k: m[k] for k in ("app", "made", "files")}))
show(GUIDE); write(r"faceted stone", LATER); tap(r"^(Add goal|Just add it)$", swipes=3)
backup_page(); choose(); tap(r"^Replace$", secs=60); expect(r"^Your backup is restored$", secs=90); tap(r"^OK$")
has(GUIDE, GOAL); has(GUIDE, LATER, there=False); has(MEM, MEMORY); no_crash()
step("A backup in the older format restores too.")
shutil.rmtree(TMP)
print("Backup and restore work.")
