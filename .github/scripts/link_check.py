#!/usr/bin/env python3
"""Checks on an emulator that Leaf's links with your other apps work from one end to the other.

The apps are small stand-ins (seedling-kit/test/standins.py) that carry the real link kit, signed with a key
of their own, so Android itself decides whether Leaf may open their doors. Everything a person would do is
done by tapping. Usage: link_check.py leaf.apk <folder of stand-ins> <folder for pictures>
"""
import base64, json, re, subprocess, sys, time
import xml.etree.ElementTree as ET

LEAF, DIR, OUT = sys.argv[1:4]
PKG = "com.seedling.leaf"
APPS = {"nightwise": "com.nightwise.app", "dailylog": "app.dailylog.tracker", "rockgem": "au.rockgem.guide", "workshop": "au.workshop.app"}
problems = []


def adb(*a, raw=False, check=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=180)
    if check and r.returncode: sys.exit(f"FAILED: adb {' '.join(a)}\n{r.stdout.decode()}{r.stderr.decode()}")
    return r.stdout if raw else (r.stdout + r.stderr).decode(errors="replace")


def sh(cmd): return adb("shell", cmd)


def expect(ok, what, detail=""):
    print(("ok      " if ok else "FAILED  ") + what + ("" if ok else f"\n        {str(detail)[:1500]}"), flush=True)
    if not ok: problems.append(what)


def install(name, key="link"): adb("install", "-r", "-g", f"{DIR}/{name}-{key}.apk", check=True)


def leaf(action="look", call=None):
    """Tell Leaf to look at its links again (and first to do something), and return how it sees them."""
    tag = f"t{time.time_ns()}"
    extra = f"--es call {base64.b64encode(json.dumps(call).encode()).decode()}" if call else ""
    sh(f"am broadcast --include-stopped-packages -n {PKG}/.LinkCheckReceiver --es do {action} --es tag {tag} {extra}")
    for _ in range(90):
        out = adb("logcat", "-d", "-v", "raw", "-s", "LeafLinks")
        if f"end {tag}" in out:
            out = re.split(r"^end t\d+$", out[: out.index(f"end {tag}")], flags=re.M)[-1]
            r = {j["app"]: j for j in (json.loads(l[5:]) for l in out.splitlines() if l.startswith("look "))}
            r["brief"] = next((json.loads(l[6:]) for l in out.splitlines() if l.startswith("brief ")), {})
            r["said"] = next((l[5:] for l in out.splitlines() if l.startswith("said ")), "")
            r["journal"] = "\n".join(l for l in out.splitlines() if l.startswith("journal "))
            if not r["brief"]: break
            return r
        time.sleep(1)
    log = [l for l in adb("logcat", "-d").splitlines() if re.search("seedling|LeafLinks|AndroidRuntime", l)]
    sys.exit(f"FAILED: Leaf didn't answer '{action}'\n" + "\n".join(log[-60:]))


def states(r): return {a: r[a]["state"] for a in APPS}


def open_app(name, js=None):
    """Open an app the way a person would, long enough for it to share its news (or [js]: pretend it was updated)."""
    sh(f"am force-stop {APPS[name]}")
    sh(f"am start -W -n {APPS[name]}/.MainActivity" + (f" --es js '{js}'" if js else ""))
    time.sleep(7)


# ---- the screen

def nodes():
    for _ in range(5):
        sh("uiautomator dump /sdcard/u.xml")
        x = adb("exec-out", "cat", "/sdcard/u.xml")
        if x.startswith("<?xml"): return [n.attrib for n in ET.fromstring(x[: x.rindex(">") + 1]).iter("node")]
        time.sleep(1)
    return []


def words(): return [s for n in nodes() for s in (n["text"], n["content-desc"]) if s]


def find(label, scrolls=0, under=None):
    """Where [label] is on screen. With [under], the first one below that heading, since each app has buttons of the same name."""
    for i in range(scrolls + 1):
        past = under is None
        for n in nodes():
            here = (n["text"], n["content-desc"])
            if not past: past = under in here; continue
            if label in here:
                l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
                if b - t > 20: return (l + r) // 2, (t + b) // 2
        if i < scrolls: sh("input swipe 540 1500 540 900 400"); time.sleep(1)
    return None


def tap(label, scrolls=0, wait=2.5, under=None):
    at = find(label, scrolls, under)
    if not at: raise AssertionError(f"couldn't find '{label}'; on screen: {words()[:50]}")
    sh(f"input tap {at[0]} {at[1]}"); time.sleep(wait)


def shot(name):
    with open(f"{OUT}/{name}.png", "wb") as f: f.write(adb("exec-out", "screencap", "-p", raw=True))


def page(cls="com.ancilla.core.SettingsActivity", extra="--es section apps"):
    sh(f"am force-stop {PKG}"); sh(f"am start -W -n {PKG}/{cls} {extra}"); time.sleep(5)


def home(): page("com.ancilla.core.MainActivity", "")


def photos(name, scrolls=0):
    for mode, n in (("no", "light"), ("yes", "dark")):
        sh(f"cmd uimode night {mode}"); page(); shot(f"{n}-{name}")
        for i in range(scrolls): sh("input swipe 540 1700 540 500 400"); time.sleep(1.5); shot(f"{n}-{name}-{i + 1}")
    sh("cmd uimode night no")


# ---- the checks, in the order a person would meet them

def first_look():
    r = leaf("quiet")
    expect(set(states(r).values()) == {"NOT_INSTALLED"}, "with none of the apps installed, Leaf says so", states(r))


def linked_after_leaf():
    for a in APPS: install(a)
    # Opened before Leaf has ever looked at it, so the app has to know by itself that Leaf is here.
    open_app("nightwise"); r = leaf()
    expect(r["nightwise"]["state"] == "ASKING", "an app opened before Leaf looks still shares its news", r["nightwise"])
    r.pop("nightwise")
    others = {a: (r[a]["state"], r[a]["help"]) for a in APPS if a in r}
    expect({s for s, _ in others.values()} == {"SILENT"}, "apps installed after Leaf let it in, and Leaf asks you to open them", others)
    for a in others: open_app(a)
    r = leaf()
    expect(set(states(r).values()) == {"ASKING"}, "once opened, each app waits for your OK", states(r))
    expect(all(not r[a]["data"] for a in APPS) and r["brief"]["people"] == 0, "nothing is read before you say yes", r)
    said = adb("shell", "su shell content query --uri content://app.dailylog.tracker.seedling/summary")
    expect("SecurityException" in said or "Permission Denial" in said, "anyone but Leaf is turned away at the door", said)


def connect():
    photos("asking", 2); page()
    for i in range(4): tap("Connect", 8, wait=5)
    r = leaf()
    expect(set(states(r).values()) == {"CONNECTED"}, "four taps on Connect link all four apps", states(r))
    n, d, g, w = (r[a]["data"] for a in APPS)
    b = r["brief"]
    expect(n.get("sleep_debt") == "2 h 30 min" and n.get("last_sleep_h") == 6.8 and n.get("tonight_bedtime") == "22:15", "Nightwise shares sleep, bedtime and sleep debt", n)
    expect(d.get("weight_kg") == 78.5 and d.get("water_glasses") == 0, "Daily Log shares today's log", d)
    expect(len(g.get("recent_finds", [])) == 2 and g["recent_finds"][0].get("hardness") == "6.5-7" and "121.1" not in json.dumps(g), "Rock & Gem Guide shares finds with their properties, and no coordinates", g)
    expect(w.get("jobs_overdue") == 1 and w.get("bas_gst_owed") == 255.82 and "Margaret" not in json.dumps(w) and "0400" not in json.dumps(r), "Workshop shares its figures, and names stay in the separate contact list", w)
    expect(b["people"] == 1 and "255.82" in b["bas"] and "overdue" in b["lines"] and "Coolgardie" in b["lines"], "the figures reach the briefing and the BAS", b)
    photos("connected", 2); page(); tap("What it shares", 4); shot("light-shares")


def write():
    """Leaf asks before it adds anything, and an app takes it in when it's next opened."""
    call = {"name": "app_write", "args": {"app": "Daily Log", "action": "log_water", "details": {"glasses": 2}}}
    r = leaf("tool", call)
    expect("needs your yes first. Add 2 glasses of water to Daily Log?" in r["said"], "Leaf asks before adding water to Daily Log", r["said"])
    open_app("dailylog"); r = leaf()
    expect(r["dailylog"]["data"].get("water_glasses") == 0, "nothing is added while the question is open", r["dailylog"])
    home(); shot("light-ask"); tap("Yes, do it", 6, wait=4); r = leaf()
    expect("2" in r["dailylog"]["waiting"] and r["dailylog"]["data"].get("water_glasses") == 0, "after a yes it waits for Daily Log to be opened", r["dailylog"])
    page(); find("Daily Log", 6); shot("light-waiting")
    open_app("dailylog"); shot("dailylog-done"); r = leaf()
    expect(r["dailylog"]["data"].get("water_glasses") == 2 and not r["dailylog"]["waiting"], "opening Daily Log adds the water, and Leaf hears that it went in", r["dailylog"])
    expect("500 ml" in r["journal"], "Leaf's journal says what was added", r["journal"])


def refuse():
    r = leaf("tool", {"name": "log_sets", "args": {"move": "push", "reps": "12,11,10"}})
    expect("log_workout" in r["brief"]["asked"], "after logging sets, Leaf offers to copy them to Daily Log", (r["said"], r["brief"]["asked"]))
    home(); tap("No", 6, wait=4); open_app("dailylog"); r = leaf()
    expect(not r["brief"]["asked"] and r["dailylog"]["data"].get("workouts_today") == 0 and not r["dailylog"]["waiting"], "after a no, nothing goes to Daily Log", r["dailylog"])
    r = leaf("tool", {"name": "app_write", "args": {"app": "Workshop", "action": "add_job", "details": {"text": "x"}}})
    expect("doesn't let Leaf add anything" in r["said"] and not r["brief"]["asked"], "Leaf doesn't ask for something an app can't do", r["said"])


def find_to_guide():
    r = leaf("tool", {"name": "log_find", "args": {"what": "amethyst", "where": "Gascoyne", "note": "pale"}})
    expect("add_find" in r["brief"]["asked"], "after logging a find, Leaf offers it to Rock & Gem Guide", (r["said"], r["brief"]["asked"]))
    home(); shot("light-ask-find"); tap("Yes, do it", 6, wait=4); open_app("rockgem"); r = leaf()
    top = (r["rockgem"]["data"].get("recent_finds") or [{}])[0]
    expect(top.get("name") == "Amethyst" and top.get("where") == "Gascoyne" and top.get("hardness") == "7", "after a yes, the find is in Rock & Gem Guide", top)


WRAP = "(function(){var A=SeedlingAdapter,o=A.contract;A.contract=function(){var c=o();%s;return c}})()"


def updates():
    """Your apps get updates of their own. Small ones join by themselves, new abilities ask, and big ones stop everything."""
    open_app("dailylog", WRAP % 'c.actions.push({name:"add_meal",what:"add a meal"})'); r = leaf()
    expect(r["dailylog"]["state"] == "CONNECTED" and "add a meal" in r["dailylog"]["asking"], "a new ability waits for your OK while the old link keeps working", r["dailylog"])
    page(); find("Allow", 6); shot("light-changed"); tap("Allow", 0, wait=5); r = leaf()
    expect("add_meal" in r["brief"]["can"] and not r["dailylog"]["asking"], "allowing it switches it on", r["brief"]["can"])
    open_app("dailylog", WRAP % 'c.version="2.0"'); r = leaf()
    expect(r["dailylog"]["state"] != "CONNECTED" and "changed a lot" in r["dailylog"]["asking"] and "Daily Log" not in r["brief"]["can"], "a big change stops the link until you check it", r["dailylog"])


def disconnect():
    page(); tap("What it shares", 4); tap("Disconnect", 6); shot("light-disconnect"); tap("Disconnect", wait=5); r = leaf()
    expect(r["nightwise"]["state"] == "OFF" and not r["nightwise"]["data"], "disconnecting Nightwise stops reading it and forgets its figures", r["nightwise"])
    open_app("nightwise"); r = leaf()
    expect(r["nightwise"]["state"] == "OFF" and not r["nightwise"]["asking"], "and Leaf doesn't ask again by itself", r["nightwise"])


def strangers():
    adb("uninstall", APPS["rockgem"]); install("stranger"); r = leaf()
    expect(r["rockgem"]["state"] == "STRANGER", "an app that takes Rock & Gem Guide's address is found out", r["rockgem"])
    r = leaf("tool", {"name": "app_write", "args": {"app": "Rock & Gem Guide", "action": "add_find", "details": {"name": "opal"}}})
    expect(not r["brief"]["asked"], "and is never sent anything", (r["said"], r["brief"]["asked"]))
    page(); find("Something else is answering", 6); shot("light-stranger")
    adb("uninstall", APPS["workshop"]); install("workshop", "other"); open_app("workshop"); r = leaf()
    expect(r["workshop"]["state"] != "CONNECTED" and "different key" in r["workshop"]["asking"], "a Workshop signed with another key has to ask again", r["workshop"])
    page(); find("Not now", 6, under="Workshop"); shot("light-other-key"); tap("Not now", 0, wait=4, under="Workshop"); r = leaf()
    expect(r["workshop"]["state"] == "OFF", "a no leaves it disconnected", r["workshop"])


def leaf_last():
    """The app is already open when Leaf arrives, and nothing has told either about the other."""
    for p in ("com.example.stranger", PKG): adb("uninstall", p)
    install("rockgem"); open_app("rockgem"); adb("install", "-g", LEAF, check=True)
    sh("input keyevent HOME"); time.sleep(2); sh(f"am start -W -n {APPS['rockgem']}/.MainActivity"); time.sleep(6)
    r = leaf("quiet")
    expect(r["rockgem"]["state"] == "ASKING", "it works too when Leaf is installed after the app", r["rockgem"])


adb("root"); time.sleep(3); adb("wait-for-device")
sh("settings put global window_animation_scale 0"); sh("settings put global transition_animation_scale 0")
sh("wm size 1080x2340"); sh("wm density 450")
sh("logcat -G 8M")
adb("install", "-r", "-g", LEAF, check=True)
sh(f"am start -W -n {PKG}/com.ancilla.core.MainActivity"); time.sleep(8)
for step in (first_look, linked_after_leaf, connect, write, refuse, find_to_guide, updates, disconnect, strangers, leaf_last):
    try: step()
    except Exception as e:
        shot(f"problem-{step.__name__}"); expect(False, step.__name__, f"{type(e).__name__}: {e}")
crashes = [l for l in adb("logcat", "-d", "-b", "crash").splitlines() if l.strip() and "beginning of" not in l]
expect(not crashes, "nothing crashed", "\n".join(crashes[:40]))
print(f"\n{len(problems)} problem(s)" if problems else "\nAll link checks passed")
sys.exit(1 if problems else 0)
