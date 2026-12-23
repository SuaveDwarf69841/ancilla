#!/usr/bin/env python3
"""Measures how fast Leaf opens and how much work it does in the background, for one or more debug builds.

Usage: perf.py [--model file.litertlm] [--first-wake] before=old.apk after=new.apk
--first-wake only times waking a fresh install, taking the builds in turn so that a slow moment hits both.
Prints one table. The numbers come from an emulator, so compare builds with each other, not with a phone.
"""
import os, re, statistics, subprocess, sys, time

PKG = "com.seedling.leaf"
MAIN = f"{PKG}/com.ancilla.core.MainActivity"
args = sys.argv[1:]
MODEL = args.pop(args.index("--model") + 1) if "--model" in args else None
FIRST_WAKE = "--first-wake" in args
BUILDS = [a.split("=", 1) for a in args if "=" in a]


def adb(*a, timeout=300):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=timeout)
    return r.stdout + r.stderr


def sh(cmd, **k): return adb("shell", cmd, **k)
def stop(): sh(f"am force-stop {PKG}"); time.sleep(1.5)


def perf(what, wait=90, screen="PerfActivity"):
    """Runs one measurement and returns its name=value lines."""
    adb("logcat", "-c")
    sh(f"am start --activity-clear-task -n {PKG}/.{screen} --es what {what}")  # a new screen even if the last is still open
    end = time.time() + wait
    while time.time() < end:
        log = adb("logcat", "-d", "-s", "LeafPerf")
        if f"{what} done" in log: break
        time.sleep(1)
    else: print(f"{what} timed out")
    for l in log.splitlines():
        if " E LeafPerf" in l: print(l)
    return dict(re.findall(r"LeafPerf: (\w[\w.\-]*)=(.*)", log))


def pid(): return sh(f"pidof {PKG}").strip()


def cpu_ms():
    f = sh(f"cat /proc/{pid()}/stat").rsplit(")", 1)[-1].split()
    return (int(f[11]) + int(f[12])) * 10


def pss_mb():
    m = re.search(r"TOTAL PSS:\s*(\d+)", sh(f"dumpsys meminfo {PKG}"))
    return round(int(m.group(1)) / 1024) if m else None


def idle(seconds):
    """CPU used and frames drawn while nobody touches the phone."""
    sh(f"dumpsys gfxinfo {PKG} reset"); a = cpu_ms(); time.sleep(seconds); b = cpu_ms()
    m = re.search(r"Total frames rendered: (\d+)", sh(f"dumpsys gfxinfo {PKG}"))
    return round((b - a) / seconds / 10, 1), round(int(m.group(1)) / seconds, 1) if m else None


def tap(pattern):
    sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml")
    for n in re.findall(r"<node[^>]*>", sh("cat /sdcard/u.xml")):
        if re.search(pattern, n):
            l, t, r, b = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n).groups())
            sh(f"input tap {(l + r) // 2} {(t + b) // 2}"); time.sleep(1.5); return True
    print("couldn't find", pattern); return False


def film_reply():
    """Asks a question on the Talk screen and photographs it while the reply is being written."""
    os.makedirs("reply", exist_ok=True)
    stop(); sh(f"am start -W -n {MAIN} --es tab talk"); time.sleep(5)
    tap(r'class="android.widget.EditText"'); sh("input text 'Describe%sgranite%sin%sthree%ssentences%swithout%sa%stool%s/no_think'"); time.sleep(1); tap(r'content-desc="Send"')
    began = time.time()
    for i in range(200):  # the workflow keeps only the pictures where the words changed
        with open(f"reply/{i:03d}.png", "wb") as f: subprocess.run(["adb", "exec-out", "screencap", "-p"], stdout=f, timeout=60)
        if i % 8 == 7:
            sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml")
            if "Not helpful" in sh("cat /sdcard/u.xml"): print(f"the reply on screen was finished after {time.time() - began:.0f} s"); return
        if i == 100: print("still waiting; what Leaf is doing:\n" + "\n".join(l for l in sh(f"debuggerd -j {pid()}").splitlines() if "ancilla" in l or "litertlm" in l or l.startswith('"Default')))
        time.sleep(2)
    print("the reply on screen never finished")


def measure_model(out):
    """How long the model takes, and how much memory Leaf holds while it's used and after you leave."""
    home = f"/data/data/{PKG}"
    sh(f"mkdir -p {home}/files/models"); adb("push", MODEL, f"{home}/files/models/chat.litertlm", timeout=900)
    sh(f"chown -R $(stat -c %u:%g {home}) {home}/files; restorecon -RF {home}/files")
    def ask(what):
        r = perf(what, wait=420, screen="PerfModelActivity"); out.update(r); print(what, r, flush=True)
    ask("ask"); out["pss_after_reply_mb"] = pss_mb()
    time.sleep(20); out["pss_on_screen_20s_later_mb"] = pss_mb()
    sh("input keyevent HOME"); time.sleep(15); out["pss_15s_after_leaving_mb"] = pss_mb()
    time.sleep(30); out["pss_45s_after_leaving_mb"] = pss_mb()
    ask("reload"); ask("stream"); ask("follow"); ask("talk"); film_reply()
    return out


def first_wake(apk, tag):
    """Milliseconds from starting the process until a fresh install's parts are awake, and until each has had its first turn."""
    adb("uninstall", PKG); adb("install", "-g", apk); time.sleep(8); adb("logcat", "-c")
    sh(f"am broadcast --include-stopped-packages -n {PKG}/.BackgroundCheckReceiver --es do wake --ez turns true --es tag {tag}")
    for _ in range(90):
        log = adb("logcat", "-d", "-v", "epoch")
        if "LeafCheck: all turns" in log: break
        time.sleep(1)
    began = re.search(rf"^\s*([\d.]+).*Start proc \d+:{re.escape(PKG)}/", log, re.M)
    if not began: return {}
    at = {}
    for t, what in re.findall(r"^\s*([\d.]+).*(LeafCheck: (?:woke|turn|all|end).*|keying operation)", log, re.M):
        ms = round((float(t) - float(began.group(1))) * 1000)
        if what.startswith("keying"): at["unlocks"] = at.get("unlocks", 0) + 1
        else: at["awake" if " end " in what else what[11:]] = ms
        if " end " in what: at["unlocks before awake"] = at.get("unlocks", 0)
    at["opened by"] = [l.split("opening ", 1)[1] for l in log.splitlines() if "LeafCheck: opening" in l]
    return at


def first_wakes(rounds=8):
    runs = {name: [] for name, _ in BUILDS}
    for i in range(rounds):
        for name, apk in BUILDS if i % 2 else BUILDS[::-1]:
            r = first_wake(apk, f"{name}{i}"); by = r.pop("opened by", [])
            runs[name].append(r); print(name, i, r, *(by if i > 5 else []), sep="\n  ", flush=True)
    for k in dict.fromkeys(k for rs in runs.values() for r in rs for k in r):
        print(f"first wake | {k} | " + " | ".join(f"{name} {round(statistics.median([r[k] for r in rs if k in r] or [-1]))}" for name, rs in runs.items()))


def measure(apk):
    out = {}
    adb("uninstall", PKG)
    print(adb("install", "-r", "-g", apk).strip())
    adb("logcat", "-c")
    sh(f"am start -W -n {PKG}/.DemoActivity")
    for _ in range(90):
        if "seeded" in adb("logcat", "-d", "-s", "LeafDemo"): break
        time.sleep(1)
    # One ordinary visit first, long enough for anything that is only done once per install.
    stop(); sh(f"am start -W -n {MAIN}"); time.sleep(40); stop()
    if MODEL: return measure_model(out)

    def many(what, key, n):
        rs = []
        for _ in range(n): stop(); rs.append(perf(what))
        for k in rs[0]:
            if rs[0][k].lstrip("-").isdigit(): out[k] = round(statistics.median(int(r[k]) for r in rs if k in r))
    starts = []
    for _ in range(7):
        stop(); m = re.search(r"TotalTime: (\d+)", sh(f"am start -W -n {MAIN}"))
        if m: starts.append(int(m.group(1)))
        time.sleep(3)
    out["first_frame_ms"] = round(statistics.median(starts))
    many("status", "status_ms", 5); many("opens", "opens_total_ms", 3); many("tick", "tick_ms", 3)
    stop(); sh(f"am start -W -n {MAIN}"); time.sleep(12)
    out["today_idle_cpu_pct"], out["today_idle_fps"] = idle(20)
    sh("input keyevent HOME"); time.sleep(5)
    out["background_cpu_pct"], _ = idle(20)
    out["background_pss_mb"] = pss_mb()
    return out


adb("root"); time.sleep(3); adb("wait-for-device")
sh("wm size 1080x2340"); sh("wm density 450"); sh("settings put global window_animation_scale 0"); sh("settings put global transition_animation_scale 0")
if FIRST_WAKE: first_wakes(); sys.exit()
res = {name: measure(apk) for name, apk in BUILDS}
keys = list(dict.fromkeys(k for r in res.values() for k in r))
print("\nPERF-BEGIN")
print("| measure | " + " | ".join(res) + " |"); print("|---|" + "---|" * len(res))
for k in keys: print(f"| {k} | " + " | ".join(str(r.get(k, "")) for r in res.values()) + " |")
print("PERF-END")
if re.search(r"FATAL EXCEPTION[\s\S]{0,200}" + re.escape(PKG), adb("logcat", "-d", "-s", "AndroidRuntime:E")): sys.exit("Leaf crashed during the run")
