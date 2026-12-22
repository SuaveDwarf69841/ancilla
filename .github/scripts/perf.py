#!/usr/bin/env python3
"""Measures how fast Leaf opens and how much work it does in the background, for one or more debug builds.

Usage: perf.py [--model file.litertlm] before=old.apk after=new.apk
Prints one table. The numbers come from an emulator, so compare builds with each other, not with a phone.
"""
import re, statistics, subprocess, sys, time

PKG = "com.seedling.leaf"
MAIN = f"{PKG}/com.ancilla.core.MainActivity"
args = sys.argv[1:]
MODEL = args.pop(args.index("--model") + 1) if "--model" in args else None
BUILDS = [a.split("=", 1) for a in args if "=" in a]


def adb(*a, timeout=300):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=timeout)
    return r.stdout + r.stderr


def sh(cmd, **k): return adb("shell", cmd, **k)
def stop(): sh(f"am force-stop {PKG}"); time.sleep(1.5)


def perf(what, wait=90, stay=False):
    """Runs one measurement in a fresh process and returns its name=value lines."""
    adb("logcat", "-c")
    sh(f"am start -n {PKG}/.PerfActivity --es what {what} --ez stay {'true' if stay else 'false'}")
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
    if MODEL:
        d = f"/data/data/{PKG}/files/models"
        sh(f"mkdir -p {d}"); adb("push", MODEL, f"{d}/chat.litertlm", timeout=900)
        sh(f"chown -R $(stat -c %u:%g /data/data/{PKG}/files) {d}; restorecon -R {d}")
        r = perf("ask", wait=900, stay=True)
        out.update({k: v for k, v in r.items()})
        out["model_pss_after_reply_mb"] = pss_mb()
        time.sleep(20); out["model_pss_on_screen_20s_later_mb"] = pss_mb()
        sh("input keyevent HOME")
        for t in (20, 100):
            time.sleep(t if t == 20 else 80); out[f"model_pss_{t}s_after_leaving_mb"] = pss_mb()
        stop(); out.update(perf("follow", wait=900))
        return out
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
res = {name: measure(apk) for name, apk in BUILDS}
keys = list(dict.fromkeys(k for r in res.values() for k in r))
print("\nPERF-BEGIN")
print("| measure | " + " | ".join(res) + " |"); print("|---|" + "---|" * len(res))
for k in keys: print(f"| {k} | " + " | ".join(str(r.get(k, "")) for r in res.values()) + " |")
print("PERF-END")
if re.search(r"FATAL EXCEPTION[\s\S]{0,200}" + re.escape(PKG), adb("logcat", "-d", "-s", "AndroidRuntime:E")): sys.exit("Leaf crashed during the run")
