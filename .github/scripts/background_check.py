#!/usr/bin/env python3
"""Checks on an emulator that Leaf's background work survives what a phone does to it.

- a reminder and a focus timer go off on time while the phone is in deep sleep;
- a reminder survives a restart, and one that comes due while Leaf is paused shows afterwards;
- a night's work that Android cuts short, or that ends because Leaf was closed, carries on at the
  step it was on, does no finished step twice, and isn't done again once it is complete.
Usage: background_check.py app-debug.apk
"""
import re, subprocess, sys, time

APK, PKG = sys.argv[1], "com.seedling.leaf"
problems = []


def adb(*a, check=True, timeout=180):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=timeout)
    if check and r.returncode:
        sys.exit(f"FAILED: adb {' '.join(a)}\n{r.stdout}{r.stderr}")
    return r.stdout + r.stderr


def sh(cmd, check=False):
    return adb("shell", cmd, check=check)


def expect(ok, what, detail=""):
    print(("ok      " if ok else "FAILED  ") + what + ("" if ok else f"\n        {detail}"), flush=True)
    if not ok:
        problems.append(what)


def do(action, *extras):
    """Tell Leaf to do something, and return the state it reports afterwards."""
    tag = f"t{time.time_ns()}"
    # A freshly installed app counts as stopped, and Android skips those unless asked.
    # Android stops an app that holds an urgent broadcast for 10 s, or an ordinary one for 60 s. Waking makes
    # every database for the first time, which took longer than 10 s on a machine that was still starting up.
    urgent = "" if action == "wake" else "--receiver-foreground"
    said = sh(f"am broadcast --include-stopped-packages {urgent} -n {PKG}/.BackgroundCheckReceiver --es do {action} --es tag {tag} {' '.join(extras)}")
    for _ in range(90):
        out = adb("logcat", "-d", "-v", "raw", "-s", "LeafCheck")
        if f"end {tag}" in out:
            block = out[: out.index(f"end {tag}")]
            return block[block.rindex("\nnight ") + 1 :]
        time.sleep(1)
    log = [l for l in adb("logcat", "-d").splitlines() if re.search("seedling|LeafCheck|AndroidRuntime", l)]
    sys.exit(f"FAILED: Leaf didn't answer '{action}'\n{said}\n" + "\n".join(log[-60:]))


def night(state):
    """date, steps done, current step, times closed during it, sittings, pauses, finished"""
    v = re.search(r"^night (.*)$", state, re.M).group(1)
    f = v.split("|")
    return None if len(f) < 7 else dict(date=f[0], done=[x for x in f[1].split(",") if x], current=f[2], closed=int(f[3]), sittings=int(f[4]), pauses=f[5], finished=f[6] != "0")


def wait_for(test, seconds, every=2):
    end = time.time() + seconds
    while time.time() < end:
        r = test()
        if r:
            return r
        time.sleep(every)
    return None


def shown(text):
    return text in sh("dumpsys notification --noredact")


def night_job():
    """The system's number for the nightly job: the Leaf job that needs both charging and an idle phone."""
    d = sh(f"dumpsys jobscheduler {PKG}")
    for m in re.finditer(r"JOB #u\w+/(\d+):.*?(?=\n\s*JOB #|\Z)", d, re.S):
        req = re.search(r"Required constraints:(.*)", m.group(0))
        if req and "CHARGING" in req.group(1) and "IDLE" in req.group(1):
            return m.group(1)
    return None


def run_night():
    job = wait_for(night_job, 60)
    if not job:
        sys.exit("FAILED: the nightly job isn't scheduled\n" + sh(f"dumpsys jobscheduler {PKG}")[:6000])
    print("       ", sh(f"cmd jobscheduler run -f {PKG} {job}").strip())
    return job


def steps_since(mark):
    out = adb("logcat", "-d", "-v", "raw", "-s", "LeafCheck")
    return re.findall(r"^step (\S+)$", out[out.index(mark):], re.M)


def ready():
    adb("wait-for-device"); wait_for(lambda: "1" in sh("getprop sys.boot_completed"), 180)
    adb("root", check=False); time.sleep(3); adb("wait-for-device"); time.sleep(5)
    sh("logcat -G 8M")


ready()
adb("uninstall", PKG, check=False)
adb("install", "-g", APK)
sh("settings put global stay_on_while_plugged_in 0")

s = do("wake")
s = wait_for(lambda: (lambda x: x if len(re.findall(r"^tick \w+ [1-9]", x, re.M)) == 5 else None)(do("state")), 90) or do("state")
expect(len(re.findall(r"^tick \w+ [1-9]", s, re.M)) == 5, "every part gets its first turn after waking", s)

print("\nA restart")
do("remind", "--ei minutes 2", "--es text Restartcheck"); t0 = time.time()
adb("reboot"); time.sleep(10); ready()
sh("input keyevent 82")
expect(wait_for(lambda: shown("Restartcheck"), 200), "a reminder survives a restart", sh(f"dumpsys alarm | grep -A4 {PKG}")[:1500])
print(f"        shown {time.time() - t0:.0f} s after it was set for 120 s")

print("\nPaused")
do("pause", "--ez on true"); do("remind", "--ei minutes 1", "--es text Pausecheck"); time.sleep(75)
expect(not shown("Pausecheck"), "nothing shows while Leaf is paused")
do("pause", "--ez on false")
expect(wait_for(lambda: shown("Pausecheck"), 20), "the reminder shows once Leaf is on again", do("state"))

print("\nDeep sleep")
sh("dumpsys battery unplug"); do("focus"); do("remind", "--ei minutes 2", "--es text Sleepcheck"); t0 = time.time()
sh("input keyevent 223"); time.sleep(2); sh("dumpsys deviceidle force-idle")
deep = sh("dumpsys deviceidle get deep").strip()
expect(deep == "IDLE", "the emulator is in deep sleep", deep)
at = wait_for(lambda: shown("Sleepcheck") and time.time() - t0, 240)
expect(at and 100 < at < 150, "a reminder is on time in deep sleep", f"shown after {at} s instead of 120")
at = wait_for(lambda: shown("Focus block done") and time.time() - t0, 300 - int(time.time() - t0) + 60)
expect(at and at < 340, "a focus block ends on time in deep sleep", f"shown after {at} s instead of 300")
expect(sh("dumpsys deviceidle get deep").strip() == "IDLE", "it was still asleep")
sh("dumpsys deviceidle unforce"); sh("dumpsys battery reset"); sh("input keyevent 224")

print("\nA night cut short by Android")
sh("settings put global auto_time 0"); sh("cmd alarm set-timezone Australia/Perth"); time.sleep(2)
day = sh("date +%m%d").strip(); year = sh("date +%Y").strip()
sh(f"date {day}2230{year}.00"); time.sleep(3)
do("watch", "--es slow council"); mark = do("state").splitlines()[0]
job = run_night()
s = wait_for(lambda: (lambda x: x if night(x) and night(x)["current"] == "council" else None)(do("state")), 45)
expect(s, "the night reaches the council", do("state"))
print("       ", sh(f"cmd jobscheduler timeout {PKG} {job}").strip()); time.sleep(5)
n = night(do("state"))
expect(n and not n["finished"] and "council" not in n["done"] and "memory" in n["done"] and n["pauses"], "it writes down where it stopped", n)
do("watch")  # no slow step any more
if not wait_for(lambda: night(do("state"))["finished"], 25):
    run_night()
n2 = wait_for(lambda: (lambda x: x if x["finished"] else None)(night(do("state"))), 120) or night(do("state"))
expect(n2["finished"], "it finishes the same night", n2)
seen = steps_since(mark)
expect(seen.count("council") == 2 and all(seen.count(k) == 1 for k in set(seen) - {"council"}), "no finished step ran twice", seen)
print("        steps:", " ".join(seen)); print("        log:", n2)

print("\nLeaf closed in the middle of the next night")
sh("date $(date -d @$(($(date +%s) + 86400)) +%m%d%H%M%Y.%S)"); time.sleep(3)
do("watch", "--es slow council")
run_night()
s = wait_for(lambda: (lambda x: x if night(x)["date"] != n2["date"] and night(x)["current"] == "council" else None)(do("state")), 60)
expect(s, "the next night starts and reaches the council", do("state"))
sh(f"kill -9 $(pidof {PKG})"); time.sleep(4)
do("watch")
if not wait_for(lambda: night(do("state"))["finished"], 25):
    run_night()
n3 = wait_for(lambda: (lambda x: x if x["finished"] else None)(night(do("state"))), 120) or night(do("state"))
expect(n3["finished"] and n3["sittings"] == 2, "it carries on after Leaf was closed", n3)
s = do("state")
bad = re.findall(r"^journal .*(?:problem|cancel).*$", s, re.M | re.I)
expect(not bad, "no problems in the journals", bad)
print("\n".join("        " + l for l in s.splitlines() if "Overnight" in l))
log = adb("logcat", "-d", "-s", "AndroidRuntime:E")
expect(not ("FATAL EXCEPTION" in log and PKG in log), "no crash", log[:3000])
if problems:
    sys.exit(f"\nFAILED: {len(problems)} of the checks: " + "; ".join(problems))
print("\nAll background checks passed.")
