#!/usr/bin/env python3
"""Temporary: repeats the update check's steps many times to find where its memory goes missing."""
import os, pathlib, subprocess, sys, time
src = pathlib.Path(__file__).with_name("update_check.py").read_text()
exec(src[: src.index('adb("root")')])
ROUNDS, LOAD = int(os.environ["ROUNDS"]), int(os.environ["LOAD"])


def files():
    return " ".join(adb("shell", f"ls -l /data/data/{PKG}/databases | grep memory", check=False).split())


def notes():
    log = adb("logcat", "-d", check=False).splitlines()
    return "\n".join(l for l in log if any(w in l for w in ("sqlcipher", "SQLite", "DefaultDatabaseErrorHandler", "Force stopping", "FATAL", "memory.MainActivity")))[-3500:]


def there(): return find(MEMORY, swipes=6) is not None


adb("root"); time.sleep(3); adb("wait-for-device")
adb("shell", "wm", "size", "1080x2340"); adb("shell", "wm", "density", "450")
for _ in range(LOAD): subprocess.Popen(["adb", "shell", "while :; do :; done"])
tally = {}
for i in range(ROUNDS):
    adb("uninstall", PKG, check=False); adb("install", OLD)
    for p in ("POST_NOTIFICATIONS", "RECORD_AUDIO", "CAMERA"): adb("shell", "pm", "grant", PKG, f"android.permission.{p}", check=False)
    adb("logcat", "-c")
    show(MAIN); tap(r"^(Start|Wake) Leaf$"); time.sleep(6)
    save(GUIDE, r"faceted stone", GOAL, r"^(Add goal|Just add it)$")
    # The same steps and waits as the update check, with a look at the screen just before Leaf is stopped.
    show(MEM); tap(r"worth (remembering|keeping)", field=True)
    adb("shell", "input", "text", MEMORY); adb("shell", "input", "keyevent", "111"); time.sleep(1.5)
    at = find(r"^Remember$"); adb("shell", "input", "tap", str(at[0]), str(at[1])); time.sleep(3.5)
    shot = subprocess.Popen(["adb", "exec-out", "screencap", "-p"], stdout=open(f"shots/{i}.png", "wb"))
    size = files(); shot.wait()
    show(MEM); old = there()
    if not old: print(f"round {i}: missing in the OLD version, tapped {at}, files before stop: {size}\n{words(nodes())}\n{notes()}")
    else: os.remove(f"shots/{i}.png")
    adb("logcat", "-c"); adb("install", "-r", NEW)
    show(MAIN); show(GUIDE); show(MEM); new = there()
    # Long enough on screen for the ready-made keys to be saved, then opened with them.
    time.sleep(12); show(MEM); again = there()
    if old and not (new and again): print(f"round {i}: LOST BY THE UPDATE ({new}, {again}), files: {files()}\n{words(nodes())}\n{notes()}")
    key = f"old={old} new={new} again={again}"
    tally[key] = tally.get(key, 0) + 1
    print(f"round {i}: {key}; crash: {bool(crashed())}", flush=True)
print("RESULT", f"load {LOAD}:", tally)
