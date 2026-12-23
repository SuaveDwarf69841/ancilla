#!/usr/bin/env python3
"""Adds Leaf's link to one of your apps, whatever version of the app is there.

    python3 add_door.py <nightwise|dailylog|rockgem|workshop|auto> <the app's project folder>

It only adds Leaf's own pieces: new files, and a few marked lines in files the app already has. Running it
again replaces those pieces with the current ones, and it also replaces the first link kit's. If the app has
changed so much that a piece no longer fits, it stops with a plain message and writes nothing at all."""
import json, pathlib, re, sys

KIT = pathlib.Path(__file__).resolve().parent
PKG = {"nightwise": "com.nightwise.app", "dailylog": "app.dailylog.tracker", "rockgem": "au.rockgem.guide", "workshop": "au.workshop.app"}
NAME = {"nightwise": "Nightwise", "dailylog": "Daily Log", "rockgem": "Rock & Gem Guide", "workshop": "Workshop"}
# Where the app's own script keeps what the adapter needs: (the text to find, the same text with a way in).
HOOK = {"nightwise": ("function refresh(){M=build();", "function refresh(){M=build();window.LeafHook={M:M,sample:!!S.sample};"),
        "workshop": ("const S={stock:", "const S=window.LeafHook={stock:")}
CERT = "6f57de191471addd8b7e650f85befa43c673d68bfb764e48982cadbedbb21e59"  # SHA-256 of Leaf's signing certificate
NOTE = "<!-- Seedling: lets Leaf, your private on-phone guide, read a summary and show its mascot here. -->"


class Stop(Exception):
    pass


def one(files, what):
    files = [f for f in files if "/build/" not in f.as_posix() and "/node_modules/" not in f.as_posix()]
    if len(files) != 1: raise Stop(f"expected one {what}, found {len(files)}: {[str(f) for f in files]}")
    return files[0]


def once(text, old, new, where):
    if text.count(old) != 1: raise Stop(f"{where}: expected to find this once, found it {text.count(old)} times: {old!r}")
    return text.replace(old, new)


def page(app, html, where):
    """Takes out any earlier link and puts the current one in before the page ends."""
    html = re.sub(re.escape(NOTE) + r"\s*(<script>.*?</script>\s*){1,2}", "", html, flags=re.S)
    if "SeedlingAdapter" in html: raise Stop(f"{where}: part of an earlier link is still there and isn't where it was expected")
    if app in HOOK:
        plain, hooked = HOOK[app]
        if html.count(hooked) != 1: html = once(html, plain, hooked, where)
    scripts = f"{NOTE}\n<script>\n{(KIT / f'adapter-{app}.js').read_text()}</script>\n<script>\n{(KIT / 'seedling.js').read_text()}</script>\n"
    at = html.rfind("</body>")
    return html[:at] + scripts + html[at:] if at >= 0 else html.rstrip("\n") + "\n" + scripts


def manifest(app, xml, where):
    pkg = PKG[app]
    # Since Android 11 an app can't tell that another is installed unless it names it here.
    if '<package android:name="com.seedling.leaf" />' not in xml:
        see = '<package android:name="com.seedling.leaf" />'
        xml = xml.replace("<queries>", f"<queries>\n        {see}", 1) if "<queries>" in xml else once(xml, "<application", f"<queries>{see}</queries>\n    <application", where)
    if f"{pkg}.permission.SEEDLING" in xml: return xml
    xml = once(xml, "<application", "<!-- Only an app signed with Leaf's key can open the Seedling door. -->\n"
               f'    <permission android:name="{pkg}.permission.SEEDLING" android:protectionLevel="signature|knownSigner"\n'
               '        android:knownCerts="@array/seedling_known_certs" />\n    <application', where)
    return once(xml, "</application>", f'    <provider android:name=".SeedlingProvider" android:authorities="{pkg}.seedling"\n'
                f'            android:exported="true" android:permission="{pkg}.permission.SEEDLING" />\n    </application>', where)


def bridge(code, new, where):
    """Hands the page its way to talk to the door, next to the app's own bridge."""
    if '"SeedlingNative"' in code: return code
    m = re.search(r"^([ \t]*)(\w+)\.(addJavascriptInterface|setWebViewClient)\(", code, flags=re.M)
    if not m: raise Stop(f"{where}: couldn't find where the app sets up its page")
    line = f'{m[1]}{m[2]}.addJavascriptInterface({new}SeedlingNative(this), "SeedlingNative")' + (";" if new else "")
    return code[: m.start()] + line + "\n" + code[m.start():]


def run(app, root):
    pkg, out = PKG[app], {}
    java = {f"{n}.java": (KIT / f"{n}.java").read_text().replace("__PKG__", pkg) for n in ("SeedlingProvider", "SeedlingNative")}
    certs = ('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <!-- SHA-256 of Leaf\'s signing certificate. -->\n'
             f'    <string-array name="seedling_known_certs">\n        <item>{CERT}</item>\n    </string-array>\n</resources>\n')
    if app in ("nightwise", "rockgem"):
        main = one(root.rglob("app/src/main/AndroidManifest.xml"), "AndroidManifest.xml").parent
        src = main / "java" / pathlib.Path(*pkg.split("."))
        out[main / "AndroidManifest.xml"] = manifest(app, (main / "AndroidManifest.xml").read_text(), "AndroidManifest.xml")
        act = one([*src.glob("MainActivity.kt"), *src.glob("MainActivity.java")], "MainActivity")
        out[act] = bridge(act.read_text(), "" if act.suffix == ".kt" else "new ", act.name)
        pages = [main / "assets/index.html", main.parents[2] / "web/index.html"] if app == "nightwise" else [main / "assets/www/index.html"]
        out.update({src / n: t for n, t in java.items()})
        out[main / "res/values/seedling.xml"] = certs
    else:  # these two build their Android project from scratch every time, so the pieces wait in seedling/
        pages = [root / ("www/index.html" if app == "dailylog" else "index.html")]
        out.update({root / "seedling" / n: t for n, t in java.items()})
        out[root / "seedling/seedling.xml"] = certs
        if app == "dailylog":
            for n in ("MainActivity.java", "patch_manifest.py", "add.sh"): out[root / "seedling" / n] = (KIT / "dailylog" / n).read_text()
            out[root / "package.json"] = hook((root / "package.json").read_text())
        else:
            m = root / "make-android.sh"
            out[m] = maker(app, m.read_text())
    found = [p for p in pages if p.exists()]
    if not found: raise Stop(f"couldn't find the app's page ({pages[0]})")
    for p in found: out[p] = page(app, p.read_text(encoding="utf-8"), p.name)
    changed = [p for p, t in out.items() if not p.exists() or p.read_text(encoding="utf-8") != t]
    for p in changed:
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(out[p], encoding="utf-8")
    return [p.relative_to(root).as_posix() for p in changed]


def hook(package):
    """Daily Log: Capacitor itself puts the door into the Android project, each time it copies the page in."""
    p = json.loads(package)
    now, add = p.get("scripts", {}).get("capacitor:sync:after", ""), "bash seedling/add.sh"
    if add in now: return package
    p.setdefault("scripts", {})["capacitor:sync:after"] = f"{now} && {add}" if now else add
    return json.dumps(p, indent=2, ensure_ascii=False) + "\n"


def maker(app, sh):
    """Workshop: the same three pieces, inside the script that writes its Android project."""
    if "SeedlingProvider.java" not in sh:
        sh = once(sh, 'cp "$ROOT/index.html" "$B/app/src/main/assets/index.html"\n', 'cp "$ROOT/index.html" "$B/app/src/main/assets/index.html"\n\n'
                  "# ---------- Seedling: Leaf's reader door (only Leaf can open it) ----------\n"
                  'cp "$ROOT/seedling/SeedlingProvider.java" "$ROOT/seedling/SeedlingNative.java" "$B/app/src/main/java/au/workshop/app/"\n'
                  'cp "$ROOT/seedling/seedling.xml" "$B/app/src/main/res/values/seedling.xml"\n', "make-android.sh")
    return bridge(manifest(app, sh, "make-android.sh"), "new ", "make-android.sh")


def which(root):
    """Which of the four apps this is, by the package name its project is built with."""
    files = [*root.rglob("app/build.gradle.kts"), *root.rglob("app/build.gradle"), root / "capacitor.config.json", root / "make-android.sh"]
    text = "\n".join(f.read_text(encoding="utf-8", errors="replace") for f in files if f.exists())
    here = [app for app, pkg in PKG.items() if re.search(re.escape(pkg) + r"\b", text)]
    if len(here) != 1: sys.exit("Nothing was changed. This doesn't look like Nightwise, Daily Log, Rock & Gem Guide or Workshop.")
    return here[0]


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in (*PKG, "auto"): sys.exit(__doc__)
    folder = pathlib.Path(sys.argv[2]).resolve()
    name = which(folder) if sys.argv[1] == "auto" else sys.argv[1]
    try:
        changed = run(name, folder)
    except Stop as e:
        sys.exit(f"Nothing was changed. Leaf's link doesn't fit this version of {NAME[name]}: {e}")
    print(f"{NAME[name]}: " + ("already has the current link." if not changed else "Leaf's link added.\n  " + "\n  ".join(changed)))
