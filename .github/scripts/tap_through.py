#!/usr/bin/env python3
"""Uses Leaf the way a person would: taps, types, and checks what the screen says afterwards.
tap_through.py <folder for pictures> <light|dark>. Prints one TAPS line per flow."""
import re, subprocess, sys, time
import xml.etree.ElementTree as ET

PKG = "com.seedling.leaf"
OUT, THEME = sys.argv[1], sys.argv[2]


def adb(*a, raw=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=120).stdout
    return r if raw else r.decode(errors="replace")


def shot(name):
    with open(f"{OUT}/{THEME}-tap-{name}.png", "wb") as f:
        f.write(adb("exec-out", "screencap", "-p", raw=True))


def nodes():
    for _ in range(5):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("exec-out", "cat", "/sdcard/u.xml")
        if x.startswith("<?xml"):
            return [n.attrib for n in ET.fromstring(x[: x.rindex(">") + 1]).iter("node")]
        time.sleep(1)
    return []


def says(n):
    return (n["text"], n["content-desc"])


def find(label, scrolls=0):
    """The node that says exactly [label], swiping down the page up to [scrolls] times to reach it."""
    for i in range(scrolls + 1):
        for n in nodes():
            if label in says(n):
                l, t, r, b = map(int, re.findall(r"\d+", n["bounds"]))
                if b - t > 20: return (l + r) // 2, (t + b) // 2
        if i < scrolls: adb("shell", "input", "swipe", "540", "1500", "540", "900", "400"); time.sleep(1)
    return None


def need(label, scrolls=0):
    at = find(label, scrolls)
    if not at: raise AssertionError(f"couldn't find '{label}'; on screen: {[s for n in nodes() for s in says(n) if s][:40]}")
    return at


def tap(label, scrolls=0, wait=1.5):
    x, y = need(label, scrolls)
    adb("shell", "input", "tap", str(x), str(y)); time.sleep(wait)


def write(words):
    adb("shell", "input", "text", words.replace(" ", "%s")); time.sleep(1)


def back():
    adb("shell", "input", "keyevent", "BACK"); time.sleep(1.5)


def show(cls, *extra):
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/{cls}", *extra); time.sleep(4)


def sets():
    show("com.ancilla.body.TrainingActivity", "--es", "log", "legs")
    tap("More in set 1"); tap("Save"); time.sleep(1)
    for _ in range(5):
        if any(n["text"].startswith("Done today: reverse lunges") for n in nodes()): shot("sets"); return
        adb("shell", "input", "swipe", "540", "1500", "540", "900", "400"); time.sleep(1)
    raise AssertionError("the saved sets are not on screen")


def habits():
    """'read' sits beside 'read 20 minutes', so this also checks that one never stands in for the other."""
    show("com.ancilla.mind.MainActivity")
    tap('A habit, like "stretch"', 6); write("read"); shot("habit-typed")
    tap("Add", 2); need("Read"); shot("habit-sheet")
    tap("5"); tap("Start", wait=3)
    need("0 of 5 days this week", 3)
    tap("Mark read done today", wait=3); need("read, done today"); need("1 of 5 days this week"); need("Mark read 20 minutes done today"); shot("habit-done")
    tap("read, done today", wait=3); need("Mark read done today"); need("0 of 5 days this week")
    tap("Stop tracking read"); shot("habit-stop"); tap("Stop tracking", wait=3)
    if find("Mark read done today"): raise AssertionError("the dropped habit is still listed")
    need("Mark read 20 minutes done today")


def today():
    show("com.ancilla.core.MainActivity")
    tap("Mark read 20 minutes done today", 8, wait=4); need("read 20 minutes, done today")


def talk():
    show("com.ancilla.core.MainActivity")
    tap("Ask Leaf anything", 3, wait=2); write("What should I cut first today?"); shot("talk-typing")
    back()
    tap("Guide"); shot("talk-mode"); back()
    tap("Ask about a photo"); shot("talk-photo"); back()
    tap("Send", wait=12); shot("talk-reply"); tap("Keep this", wait=3)
    if find("Keep this"): raise AssertionError("the reply can be kept twice")
    show("com.ancilla.memory.MainActivity"); need("Newest", 6); shot("talk-kept")


def records():
    """With no AI model on this phone, Leaf answers with the records it found, so they can be checked word for word."""
    for q, want in (("How did I sleep last night?", "Sleep last night: 7.2 h"), ("How much water have I had?", "Water today: 5 glasses"),
                    ("What do I weigh?", "Weight: not recorded"), ("Is my stretch habit done today?", "Done today")):
        show("com.ancilla.core.MainActivity")
        tap("Ask Leaf anything", 3, wait=2); write(q); back(); tap("Send", wait=8)
        text = " ".join(s for n in nodes() for s in says(n) if s)
        if want not in text: shot("records"); raise AssertionError(f"asked '{q}', '{want}' isn't in the reply: {text[-600:]}")
        if "Records:" in text or "use only what fits" in text: shot("records"); raise AssertionError("the reply shows notes meant for the model")
    shot("records")


def talk_again():
    """Something you said can be changed, copied or deleted, and older talks load when you scroll back."""
    q = "Is my stretch habit done today?"
    page = ("com.ancilla.core.MainActivity", "--es", "tab", "talk")
    show(*page); tap(q, wait=2); need("Copy both"); shot("talk-about"); tap("Change it first", wait=2)
    if not any(q in says(n) and n["class"].endswith("EditText") for n in nodes()): raise AssertionError("the question isn't back in the box")
    show(*page); tap(q, wait=2); tap("Delete both", wait=2); tap("Delete", wait=2)
    if find(q): raise AssertionError("the deleted question is still in Talk")
    for _ in range(25):
        adb("shell", "input", "swipe", "540", "700", "540", "1700", "80")
        if find("Show earlier"): break
    tap("Show earlier", wait=2); shot("talk-earlier")
    if find("Show earlier") and not find("Older question 1"): raise AssertionError("no older talk was added")


def journal():
    """Writing a page, changing it, filling in a day that was missed, and deleting."""
    from datetime import date, timedelta
    day = date.fromisoformat(adb("shell", "date", "+%F").strip()) - timedelta(days=1)
    said = f"{day:%A} {day.day} {day:%B}"
    page = "com.ancilla.memory.JournalActivity"
    if day.day < 28: show(page); need("A month ago today", 2)  # a short month has no such day
    show(page); tap("What's worth keeping from today?"); write("Swept the shed"); back(); tap("Keep it", wait=3)
    tap("Swept the shed", 6, wait=2); shot("journal-read"); tap("Change it", wait=2); write(" twice"); back(); tap("Save", wait=3); need("Swept the shed twice", 6)
    show(page); tap(f"{said}, nothing written", 3, wait=2); write("Rained all day"); back(); shot("journal-missed"); tap("Keep it", wait=3)
    show(page); need(f"{said}, written", 3); shot("journal-weeks"); tap("Rained all day", 6, wait=2); tap("Delete", wait=2); tap("Delete", wait=3)
    show(page); need(f"{said}, nothing written", 3)
    show("com.ancilla.memory.MainActivity"); tap("Search your memories"); write("shed twice"); tap("Search", wait=3)
    if not any("Swept the shed twice" in s for n in nodes() for s in says(n)): raise AssertionError("Memory doesn't find the page by its new words")


def focus():
    show("com.ancilla.mind.MainActivity")
    tap("Start", wait=4); need("left" if find("left") else "End early"); shot("focus")
    tap("End early", wait=3); need("Start")


GUIDE = "com.ancilla.core.GuideActivity"


def step():
    """A step made smaller from Today: the small one takes its place, and the big one comes back after it."""
    show("com.ancilla.core.MainActivity")
    tap("Sort the rough into cut and keep", 8); shot("step-sheet")
    tap("Make it smaller"); tap("Just set up for it"); shot("step-smaller")
    tap("Start with this today", wait=3); small = "Set up for: sort the rough into cut and keep"
    need(small, 2); shot("step-today")
    if find("Done: Sort the rough into cut and keep"): raise AssertionError("the big step is still on for today beside its smaller one")
    tap(f"Done: {small}", 1, wait=3)  # it can sit half behind the tab bar
    if find(small): raise AssertionError("a finished step is still listed")
    show(GUIDE); tap("Sort the rough into cut and keep", 3); tap("Another day"); shot("step-day"); tap("In a week", wait=3)
    show(GUIDE); need("Done lately", 8); tap(small, 3); tap("Put it back", wait=3)
    show(GUIDE); need(f"Done: {small}", 3)


def goal():
    """A new goal broken down by hand (the test phone has no thinking model), and its small step on Today."""
    show(GUIDE)
    field = None
    for _ in range(8):
        field = next((n for n in nodes() if n["class"].endswith("EditText") and "faceted stone" in n["text"]), None)
        if field: break
        adb("shell", "input", "swipe", "540", "1500", "540", "900", "400"); time.sleep(1)
    if not field: raise AssertionError("no field for a new goal")
    l, t, r, b = map(int, re.findall(r"\d+", field["bounds"])); adb("shell", "input", "tap", str((l + r) // 2), str((t + b) // 2)); time.sleep(1.5)
    write("Learn to weld"); back(); tap("Break it down", 2, wait=3); shot("goal-sheet")
    tap("The first thing to do"); write("Book a beginner class"); back()
    tap("One small thing to begin", 2); write("Find two classes nearby"); shot("goal-typing"); back()
    tap("Use these steps", 3, wait=3)
    show(GUIDE); need("Done: Find two classes nearby", 8); need("Done: Book a beginner class", 2); shot("goal-steps")
    show("com.ancilla.core.MainActivity"); need("Find two classes nearby", 8); shot("goal-today")


def focus_week():
    show("com.ancilla.mind.MainActivity")
    tap("See your focus this week", 2, wait=2); need("The last seven days"); shot("week-focus"); back()


def person():
    show("com.ancilla.core.GuideActivity", "--es", "section", "people")
    tap("Add someone", 4); tap("Name"); write("Priya"); shot("person-sheet")
    b = next((n["bounds"] for n in nodes() if "Add" in says(n)), "[0,0][0,0]")
    _, top, _, bottom = map(int, re.findall(r"\d+", b))
    if bottom - top < 120: raise AssertionError(f"the keyboard hides the Add button: {b}")
    tap("Add", wait=3); need("Priya", 4)  # a button behind the keyboard can still look fine in the numbers above
    show("com.ancilla.core.GuideActivity", "--es", "section", "people")
    need("Time to say hello"); tap("We talked", wait=2); need("In touch with Sam"); shot("person-talked"); tap("Undo", wait=2); need("Time to say hello")
    tap("Sam"); need("Remove Sam"); tap("Monthly"); shot("person-change"); tap("Save", wait=2); need("16 days since you were in touch, every month", 2)


def decide():
    """A decision is kept, can be settled, and comes back when it's searched for."""
    at = ("com.ancilla.core.GuideActivity", "--es", "section", "decide")
    show(*at); tap("The decision, and the options you see"); write("Two markets or one in March"); back()
    tap("Think it through", wait=6); need("I've decided", 4); shot("decide-thought")
    show(*at); need("Still deciding", 2); shot("decide-list"); tap("Two markets or one in March", wait=2)
    tap("What you chose, once you know", 4); write("One market"); back(); tap("I've decided", 2, wait=3)
    show(*at); need("Decided", 2); need("One market", 2); show("com.ancilla.core.MainActivity"); need("You decided: Buy the trim saw", 10)
    adb("shell", "input", "swipe", "540", "1300", "540", "900", "400"); time.sleep(1); shot("decide-today")  # clear of the tab bar
    tap("How did it go?", wait=3); need("Buy the trim saw"); tap("Well"); shot("decide-went")
    show("com.ancilla.core.SearchActivity"); write("markets"); time.sleep(3); back(); need("You chose: One market", 2)


def bench():
    show("com.ancilla.knowledge.LearnActivity")
    tap("Jasper pendant", 8); tap("30m"); tap("What did you do?"); write("sanded the back"); shot("bench-sheet")
    tap("Log progress", wait=3); need("3 h 55 min at the bench", 2); shot("bench")


def lesson():
    """Read the next lesson, answer its questions, miss one, and see it counted."""
    show("com.ancilla.knowledge.LearnActivity")
    tap("Sleep", 4); need("2 of 4 lessons read"); shot("guide"); tap("Next lesson", wait=3)
    need("Lesson 3 of 4, Sleep"); shot("lesson-read"); tap("Ask me about it", 6, wait=3)
    tap("Your answer (optional)"); write("no idea"); back(); tap("Check it", wait=3); shot("lesson-check")
    tap("Show answer", 3); tap("See where this comes from", 3); shot("lesson-where"); tap("Back to the card", 6); tap("Again", wait=2)
    for _ in range(12):
        if find("Back to Learn"): break
        tap("Show answer", 3); tap("Good", 3, wait=2)
    if not any("1 lesson read." in n["text"] for n in nodes()): raise AssertionError("the sitting doesn't say what was done")
    shot("lesson-done"); tap("Back to Learn", wait=3)
    need("3 of 4 lessons. Next: Tracking", 4)


def learned():
    show("com.ancilla.knowledge.LearnedActivity")
    tap("Practise what slipped", wait=3); need("Which is it?"); shot("practise-choose")
    show("com.ancilla.knowledge.LearnedActivity")
    tap("Calisthenics", 6); need("Ask me about this"); shot("learned-topic"); tap("Ask me about this", wait=3); need("Show answer", 2)


def web():
    """From a memory to one it is linked to, then the whole web, moved by hand."""
    show("com.ancilla.memory.MainActivity")
    tap("Search your memories"); write("jasper"); tap("Search", wait=3)
    hit = next((n["text"] for n in nodes() if "jasper" in n["text"].lower() and len(n["text"]) > 20), None)
    if not hit: raise AssertionError("no memory found for jasper")
    tap(hit); need("Linked to"); shot("memory-linked")
    show("com.ancilla.memory.MainActivity")
    tap("Explore the web", 4, wait=3); need("Your web")
    adb("shell", "input", "swipe", "540", "1200", "300", "900", "400"); shot("web-moved")


def lists():
    show("com.ancilla.core.ListsActivity")
    tap("Workshop"); tap("Add an item"); write("salt and vinegar"); tap("Add")
    need("salt and vinegar"); shot("lists"); back()
    tap("Done: salt and vinegar", 3, wait=2); need("Put back: salt and vinegar", 3)
    tap("Put back: salt and vinegar", wait=2); need("Done: salt and vinegar", 2)
    show("com.ancilla.core.ListsActivity")
    tap("New list"); tap('Name, like "camping"'); write("camping"); shot("lists-new"); tap("Start the list", wait=2)
    need("Nothing here yet."); tap("Add an item"); write("tent pegs"); tap("Add"); need("Done: tent pegs")
    show("com.ancilla.core.ListsActivity"); tap("Camping"); need("Done: tent pegs")  # still there after Leaf is closed
    tap("Delete this list", 3); need("Delete the camping list?"); shot("lists-delete"); tap("Cancel"); need("Done: tent pegs")
    tap("Delete this list", 3); tap("Delete", wait=2)
    for again in (False, True):  # straight away, and after Leaf is closed
        if again: show("com.ancilla.core.ListsActivity")
        if find("Camping"): raise AssertionError("the deleted list is still there")
        tap("Workshop"); need("Done: salt and vinegar", 2); tap("Shopping"); need("Done: oats", 2)


def week():
    show("com.ancilla.body.MainActivity")
    tap("Resting heart", 3, wait=2); need("The last seven days"); shot("week-heart"); back()
    tap("Steps, aim 10,500", wait=2); need("The last seven days"); shot("week-steps"); back()


def rest():
    show("com.ancilla.body.TrainingActivity", "--es", "log", "legs")
    tap("Rest 1 min", 2, wait=2); need("Skip"); shot("rest"); tap("Skip"); need("Rest 1 min")
    tap("Rest 1 min", wait=60); need("Next set"); time.sleep(8); need("Rest 1 min")


def welcome():
    """What training says after twelve days off."""
    try:
        adb("shell", "am", "start", "-W", "-n", f"{PKG}/.DemoActivity", "--ei", "away", "12"); time.sleep(3)
        show("com.ancilla.body.TrainingActivity"); need("Welcome back"); shot("welcome")
        show("com.ancilla.body.MainActivity"); need("Welcome back, an easy one", 8); shot("welcome-body")
    finally:
        adb("shell", "am", "start", "-W", "-n", f"{PKG}/.DemoActivity", "--ei", "away", "0"); time.sleep(3)
    show("com.ancilla.body.TrainingActivity"); need("Today's session")


def steps():
    """A guide keeps its place when you leave it, swipes both ways, and ends."""
    show("com.ancilla.knowledge.MainActivity")
    tap("Step-by-step guides", 1, wait=2); shot("steps-pick"); tap("Soldering a bezel", wait=2)
    n = int(next(t for x in nodes() for t in says(x) if t.startswith("Step 1 of ")).split()[-1])
    tap("Next"); need(f"Step 2 of {n}")
    adb("shell", "input", "swipe", "900", "1100", "200", "1100", "120"); time.sleep(1); need(f"Step 3 of {n}"); shot("steps")
    adb("shell", "input", "swipe", "200", "1100", "900", "1100", "120"); time.sleep(1); need(f"Step 2 of {n}")
    show("com.ancilla.knowledge.MainActivity")
    tap("Step-by-step guides", 1, wait=2); need(f"Carry on at step 2 of {n}"); tap("Soldering a bezel", wait=2); need(f"Step 2 of {n}")
    for _ in range(n - 2): tap("Next", wait=0.5)
    tap("Finish"); need(f"All {n} steps done"); shot("steps-done"); tap("Close"); need("Library")


def rest_day():
    """Training after a very short night."""
    demo = lambda h: (adb("shell", "am", "start", "-W", "-n", f"{PKG}/.DemoActivity", "--ef", "slept", h), time.sleep(3))
    try:
        demo("4.0"); show("com.ancilla.body.TrainingActivity"); need("Rest today"); need("Ten minutes of mobility"); shot("rest-day")
    finally:
        demo("7.2")
    show("com.ancilla.body.TrainingActivity"); need("Today's session")


def skills():
    """Tapping a branch of the tree goes to that skill's card."""
    show("com.ancilla.core.StatsActivity"); time.sleep(1)
    b = next(n["bounds"] for n in nodes() if n["content-desc"].startswith("Your skills: Rest "))
    l, t, r, _ = map(int, re.findall(r"\d+", b))
    adb("shell", "input", "tap", str(l + (r - l) * 3 // 4), str(t + 150)); time.sleep(2)  # Trade, the top branch on the right
    need("Trade"); need("At 30: cash-flow forecast in the business sidekick"); shot("skills")


def search():
    show("com.ancilla.core.MainActivity", "--es", "tab", "life")
    tap("Find anything", wait=3)
    if "mInputShown=true" not in adb("shell", "dumpsys", "input_method"): raise AssertionError("the keyboard didn't open with the search box")
    write("flux"); time.sleep(3); need("flux"); need("Workshop, ticked off"); shot("find-list")
    show("com.ancilla.core.SearchActivity"); write("jasper"); time.sleep(3)
    back(); need("Memories", 3); need("In the library", 5); shot("find")
    tap("Polishing jasper: cerium oxide on felt worked better than tin oxide")  # the last memory, so just above the library
    tap("See what it's linked to", wait=4); need("Forget this", 2); shot("find-memory")
    show("com.ancilla.core.SearchActivity"); need("Looked for lately"); shot("find-recent"); tap("jasper", wait=3); need("Memories", 3)
    show("com.ancilla.core.SearchActivity"); write("preform"); time.sleep(3)
    tap("Dop and preform the jasper blank", wait=3); need("Make it smaller"); shot("find-step")
    show("com.ancilla.core.SearchActivity"); write("cut first"); time.sleep(3); back(); need("From your talks", 3); shot("find-talk")
    show("com.ancilla.core.SearchActivity"); write("fingerprint"); time.sleep(3); tap("Privacy", wait=3); need("Lock Leaf")
    show("com.ancilla.core.SearchActivity"); write("zzzebra"); time.sleep(3); need('Nothing on "zzzebra"'); shot("find-none")


def weeks():
    """Filling in a day you forgot, then clearing it, and the mood calendar."""
    from datetime import date, timedelta
    day = date.fromisoformat(adb("shell", "date", "+%F").strip()) - timedelta(days=2)
    said = f"{day:%A} {day.day} {day:%B}"
    show("com.ancilla.mind.MainActivity")
    tap("Tidy the bench, 1 of 1 day this week. See its weeks", 6, wait=2); shot("habit-weeks")
    tap(f"{said}, not done", wait=2); need(f"{said}, done"); shot("habit-filled"); back()
    need("2 of 1 day this week")
    tap("Tidy the bench, 2 of 1 day this week. See its weeks", wait=2); tap(f"{said}, done", wait=2); need(f"{said}, not done"); back()
    need("1 of 1 day this week")
    show("com.ancilla.mind.MainActivity"); tap("See the last eight weeks", 3, wait=2); need("How you've been"); shot("mood-weeks")
    # Pulling the handle a little lets it spring back; pulling it down closes the sheet.
    top = min(int(re.findall(r"\d+", n["bounds"])[1]) for n in nodes() if n["class"].endswith("ScrollView")) + 40
    adb("shell", "input", "swipe", "540", str(top), "540", str(top + 90), "600"); time.sleep(1); need(f"{day + timedelta(days=2):%A} {(day + timedelta(days=2)).day} {day + timedelta(days=2):%B}, good")
    adb("shell", "input", "swipe", "540", str(top), "540", str(top + 700), "300"); time.sleep(1.5)
    if find("The stronger the colour, the better the day. Faint days have nothing logged."): raise AssertionError("the sheet didn't close when pulled down")
    tap("See the last eight weeks", 3, wait=2); adb("shell", "input", "tap", "540", "250"); time.sleep(1.5)
    if find("The stronger the colour, the better the day. Faint days have nothing logged."): raise AssertionError("a tap above the sheet didn't close it")


def widget():
    """Ticks the next step off from the home screen widget, and checks Leaf agrees."""
    show(".WidgetPreviewActivity".replace(".", PKG + ".", 1))
    at = next((n["content-desc"] for n in nodes() if n["content-desc"].startswith("Done: ")), None)
    if not at: raise AssertionError("the widget shows no step")
    tap(at, wait=2); show(".WidgetPreviewActivity".replace(".", PKG + ".", 1)); shot("widget-after")
    left = [n["content-desc"] for n in nodes()]
    if at in left: raise AssertionError(f"'{at}' is still on the widget")
    show("com.ancilla.core.GuideActivity")
    if find(at, 2): raise AssertionError(f"'{at}' is still open in Goals")


def tabs():
    show("com.ancilla.core.MainActivity")
    for t in ("Talk", "Life", "Leaf", "Today"): tap(t, wait=1)
    need("Today")


def lock():
    """Turns the app lock on with the phone's PIN, then checks that no way in shows anything until the PIN is given."""
    PIN, PRIVACY = "2468", ("com.ancilla.core.SettingsActivity", "--es", "section", "privacy")

    def pin(title):
        need(title); adb("shell", "input", "text", PIN); adb("shell", "input", "keyevent", "ENTER"); time.sleep(3)

    def shut(where, secret):
        need("Unlock Leaf")  # Android's own prompt, straight away; its pictures come out black
        for _ in range(3):  # the first Back only closes the keyboard
            back()
            if find("Leaf is locked"): break
        need("Leaf is locked")
        if find(secret): raise AssertionError(f"'{secret}' shows on {where} while Leaf is locked")

    adb("shell", "locksettings", "set-pin", PIN)
    try:
        show(*PRIVACY); tap("Lock Leaf", wait=3); pin("Lock Leaf"); need("Keep Leaf off the lock screen"); shot("lock-on")
        adb("shell", "input", "keyevent", "HOME"); time.sleep(1.5)
        adb("shell", "am", "start", "-W", "-n", f"{PKG}/com.ancilla.core.MainActivity"); time.sleep(3)
        need("Talk")  # back within a minute: no need to ask again
        adb("shell", "am", "start", "-W", "-n", f"{PKG}/.WidgetPreviewActivity"); time.sleep(2); shot("lock-widget")
        need("Leaf is here when you need it.")
        if any(n["content-desc"].startswith("Done: ") for n in nodes()): raise AssertionError("the widget shows your step while the lock is on")
        for where, secret in (("com.ancilla.body.MainActivity", "Readiness"), ("com.ancilla.core.VoiceActivity", "Microphone off"), ("com.ancilla.core.MainActivity", "Talk")):
            show(where); shut(where, secret)
        shot("locked"); back()  # Back leaves Leaf; it doesn't get past the lock
        if find("Talk"): raise AssertionError("Back got past the lock")
        adb("shell", "am", "start", "-W", "-n", f"{PKG}/com.ancilla.core.MainActivity"); time.sleep(3)
        if find("Leaf is locked"): tap("Unlock", wait=3)
        pin("Unlock Leaf"); need("Talk"); shot("unlocked")
        show(*PRIVACY); pin("Unlock Leaf"); tap("Lock Leaf", wait=2)
        show("com.ancilla.core.MainActivity"); need("Talk")
    finally:
        adb("shell", "locksettings", "clear", "--old", PIN)


adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "1")
# One a line, so two branches can each add a flow without clashing.
for flow in (
    sets,
    habits,
    today,
    step,
    goal,
    talk,
    records,
    talk_again,
    journal,
    focus,
    focus_week,
    person,
    decide,
    bench,
    lesson,
    learned,
    web,
    lists,
    week,
    rest,
    welcome,
    steps,
    rest_day,
    skills,
    weeks,
    search,
    widget,
    tabs,
    lock,
):
    try:
        flow(); print(f"TAPS {flow.__name__}: ok", flush=True)
    except Exception as e:
        shot(f"failed-{flow.__name__}"); print(f"TAPS {flow.__name__}: FAILED, {e}", flush=True)
