#!/usr/bin/env python3
"""Holds a hands-free conversation with Leaf on the emulator, with a stand-in for the voice and the Buds.
hands_free.py <folder for pictures> <light|dark>. Prints one TAPS line per check."""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "com.seedling.leaf"
OUT, THEME = sys.argv[1], sys.argv[2]
VOICE = f"{PKG}/com.ancilla.core.VoiceActivity"


def adb(*a, raw=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=120).stdout
    return r if raw else r.decode(errors="replace")


def shot(name):
    with open(f"{OUT}/{THEME}-hands-free-{name}.png", "wb") as f: f.write(adb("exec-out", "screencap", "-p", raw=True))


def nodes():
    for _ in range(5):
        adb("shell", "rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml")
        x = adb("exec-out", "cat", "/sdcard/u.xml")
        if x.startswith("<?xml"): return [n.attrib for n in ET.fromstring(x[: x.rindex(">") + 1]).iter("node")]
        time.sleep(1)
    return []


def on_screen(): return [s for n in nodes() for s in (n["text"], n["content-desc"]) if s]


def need(part, tries=6):
    for _ in range(tries):
        seen = on_screen()
        if any(part in s for s in seen): return
        time.sleep(1)
    raise AssertionError(f"'{part}' isn't on screen: {seen[:30]}")


def tap(label):
    for n in nodes():
        if label in (n["text"], n["content-desc"]):
            l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
            adb("shell", "input", "tap", str((l + r) // 2), str((t + b) // 2)); time.sleep(1.5); return
    raise AssertionError(f"couldn't find '{label}': {on_screen()[:30]}")


def whole(label):
    """A round button that isn't as tall as it is wide is cut off."""
    for n in nodes():
        if label in (n["text"], n["content-desc"]):
            l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
            if abs((r - l) - (b - t)) > 4: raise AssertionError(f"'{label}' is cut off: {n['bounds']}")
            return
    raise AssertionError(f"couldn't find '{label}': {on_screen()[:30]}")


def do(what, words=None):
    cmd = f"am broadcast --include-stopped-packages -n {PKG}/.RehearsalReceiver --es do {what}" + (f" --es words '{words}'" if words else "")
    adb("shell", cmd)


def logged(): return adb("logcat", "-d", "-v", "brief", "-s", "LeafTalk")


def heard(part, wait=20):
    for _ in range(wait):
        if part in logged(): return
        time.sleep(1)
    raise AssertionError(f"never logged '{part}': {logged()[-1500:]}")


def service():
    d = adb("shell", "dumpsys", "activity", "services", f"{PKG}/com.ancilla.core.TalkService")
    return "isForeground=true" in d, d


def on():
    for _ in range(8):
        if service()[0]: break
        time.sleep(1)
    else: raise AssertionError(f"the conversation has no notification: {service()[1][:1500]}")
    if "leaf-talk" not in adb("shell", "dumpsys", "notification", "--noredact"): raise AssertionError("the notification isn't showing")


def off():
    for _ in range(8):
        if "TalkService" not in service()[1].split("ServiceRecord", 1)[-1] or "ServiceRecord" not in service()[1]: return
        time.sleep(1)
    raise AssertionError(f"still listening: {service()[1][:1500]}")


def shade():
    for _ in range(4):
        adb("shell", "cmd", "statusbar", "expand-notifications"); time.sleep(2)
        if "Hands-free is on" in on_screen(): return
    raise AssertionError(f"the notification isn't in the shade: {on_screen()[:30]}")


def without_buds():
    """No Buds here, so hands-free must not start, and Leaf must say why."""
    adb("shell", "am", "force-stop", PKG); adb("shell", "am", "start", "-W", "-n", VOICE); time.sleep(4); shot("one-question")
    tap("Hands-free"); need("Connect your Buds"); need("Microphone off"); off(); shot("no-buds")
    tap("Hands-free")


def large_text():
    """With large text, the button for what's missing still fits on the screen."""
    adb("shell", "settings", "put", "system", "font_scale", "1.3")
    try:
        adb("shell", "am", "force-stop", PKG); adb("shell", "am", "start", "-W", "-n", VOICE); time.sleep(4); shot("large-text")
        for n in nodes():
            if n["text"] == "Get the language pack":
                l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
                if b - t < 120: raise AssertionError(f"the language pack button is cut off: {n['bounds']}")
                return
        raise AssertionError(f"no language pack button: {on_screen()[:30]}")
    finally: adb("shell", "settings", "put", "system", "font_scale", "1.0"); time.sleep(2)


def conversation():
    adb("shell", "am", "force-stop", PKG); adb("logcat", "-c")
    adb("shell", "am", "start", "-W", "-n", VOICE); time.sleep(3); do("on")
    tap("Hands-free"); need("Microphone on"); on(); shot("listening")
    do("say", "What grit comes after 400?"); heard("saying: Go to 600"); shot("speaking"); need("Skip the rest"); need("Microphone on")
    heard("said: Go to 600", 30); need("Listening"); shot("listening-again")


def screen_off():
    adb("shell", "input", "keyevent", "HOME"); adb("shell", "input", "keyevent", "SLEEP"); time.sleep(3)
    do("say", "Leaf, how many sets are left?"); heard("said: Two sets to go", 30); on()
    adb("shell", "input", "keyevent", "WAKEUP"); adb("shell", "wm", "dismiss-keyguard"); time.sleep(2)
    shade(); shot("notification")
    adb("shell", "cmd", "statusbar", "collapse"); time.sleep(1)


def guide():
    """Following a step-by-step guide with your hands full: "next" works after a long step, without Leaf's name."""
    do("guide"); heard("guide: Cutting a cabochon"); do("say", "next"); heard("said: Step 2 of", 40); time.sleep(34)
    adb("shell", "am", "start", "-W", "-n", VOICE, "-a", "com.ancilla.core.LOOK"); need("Listening for"); shot("guide-waiting")
    do("say", "pass me the pliers"); time.sleep(4); do("say", "Next"); heard("said: Step 3 of", 40); shot("guide")
    do("say", "go back"); heard("said: Step 2 of", 5)
    for _ in range(40):
        if logged().count("said: Step 2 of") == 2: break
        time.sleep(1)
    else: raise AssertionError("it didn't go back a step")
    if "said: I don't have an answer" in logged(): raise AssertionError("it answered something that wasn't meant for it")


def stop_by_voice():
    do("say", "What grit comes after 400?"); time.sleep(4); do("say", "Leaf, stop"); off()
    if logged().count("said: Go to 600") != 1: raise AssertionError("it finished the answer after being told to stop")
    adb("shell", "am", "start", "-W", "-n", VOICE, "-a", "com.ancilla.core.LOOK"); need("Stopped."); need("Microphone off"); off(); shot("stopped")


def stop_from_notification():
    tap("Listen"); need("Microphone on"); on()
    adb("shell", "input", "keyevent", "HOME"); time.sleep(2); shade()
    if "Stop" not in on_screen(): tap("Expand")
    tap("Stop"); adb("shell", "cmd", "statusbar", "collapse"); off()


def turning_the_phone():
    """Turning the phone neither ends a conversation nor starts one."""
    adb("shell", "am", "start", "-W", "-n", VOICE, "-a", "com.ancilla.core.LOOK"); need("Microphone off")
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    try:
        adb("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(3); off()
        adb("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(3); need("Microphone off")
        tap("Listen"); on(); adb("shell", "settings", "put", "system", "user_rotation", "1"); time.sleep(3); on(); shot("sideways"); whole("Stop")
        tap("Stop"); off(); shot("sideways-off"); whole("Listen"); tap("Listen"); on()
    finally: adb("shell", "settings", "put", "system", "user_rotation", "0"); time.sleep(3)
    tap("Close"); off()


def app_lock():
    """With Leaf locked nothing starts listening until the PIN is given. A conversation already going carries on."""
    PIN = "2468"
    adb("shell", "locksettings", "set-pin", PIN)
    try:
        do("lock"); adb("shell", "am", "force-stop", PKG); adb("logcat", "-c"); do("on")
        adb("shell", "am", "start", "-W", "-n", VOICE); time.sleep(4); need("Unlock Leaf"); off()
        adb("shell", "input", "text", PIN); adb("shell", "input", "keyevent", "ENTER"); time.sleep(3)
        need("Tap the microphone when you're ready."); need("Microphone off"); off(); shot("unlocked")
        tap("Listen"); need("Microphone on"); on()
        adb("shell", "input", "keyevent", "HOME"); adb("shell", "input", "keyevent", "SLEEP"); time.sleep(65)
        do("say", "Leaf, how many sets are left?"); heard("said: Two sets to go", 30); on()
        do("say", "Leaf, stop"); off()
        adb("shell", "input", "keyevent", "WAKEUP"); adb("shell", "am", "start", "-n", VOICE); time.sleep(5); off()
    finally:
        do("unlock"); adb("shell", "locksettings", "clear", "--old", PIN)
        adb("shell", "input", "keyevent", "WAKEUP"); adb("shell", "wm", "dismiss-keyguard"); time.sleep(2)


def probe():
    """Not a check of Leaf: what this emulator's own speech services answer."""
    do("off"); adb("shell", "am", "start", "-W", "-n", VOICE, "-a", "com.ancilla.core.LOOK"); do("probe"); heard("probe done", 60)
    for l in logged().splitlines():
        if "probe" in l: print("PROBE", l.split("probe", 1)[1].strip(), flush=True)


for flow in (without_buds, large_text, conversation, screen_off, guide, stop_by_voice, stop_from_notification, turning_the_phone, app_lock, probe):
    try: flow(); print(f"TAPS hands_free.{flow.__name__}: ok", flush=True)
    except Exception as e:
        shot(f"failed-{flow.__name__}"); print(f"TAPS hands_free.{flow.__name__}: FAILED, {e}", flush=True)
crash = adb("logcat", "-d", "-b", "crash")
print("TAPS hands_free.crashes: " + (f"FAILED, {crash[-1500:]}" if PKG in crash else "ok"), flush=True)
