#!/usr/bin/env python3
"""Makes small stand-ins for your four apps, laid out like the real ones, and links each with add_door.py.

    standins.py <empty folder> <SHA-256 of the certificate Leaf is signed with here>

None of your apps' own code is in here: each stand-in has only the few records its adapter reads. The result
is one Gradle project that builds all four, plus a stranger that claims Rock & Gem Guide's address."""
import pathlib, re, subprocess, sys, textwrap

ROOT, CERT = pathlib.Path(sys.argv[1]).resolve(), sys.argv[2].lower().replace(":", "")
KIT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(KIT))
import add_door  # noqa: E402

add_door.CERT = CERT


def put(path, text):
    f = ROOT / path
    f.parent.mkdir(parents=True, exist_ok=True)
    f.write_text(textwrap.dedent(text).lstrip("\n"))


def manifest(label, extra=""):
    return f"""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:label="{label}">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.LAUNCHER" /></intent-filter>
        </activity>{extra}
    </application>
</manifest>
"""


# A page from the app's own files, and "--es js …" to pretend something changed in the app.
def activity(pkg, base="Activity", web="WebView web = new WebView(this);", assets=""):
    return f"""package {pkg};

import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import java.io.IOException;

public class MainActivity extends {base} {{
    @Override
    public void onCreate(Bundle saved) {{
        super.onCreate(saved);
        {web}
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new Pages(this));
        setContentView(web);
        web.loadUrl("https://app.local/index.html");
    }}
}}

class Pages extends WebViewClient {{
    private final Activity a;
    Pages(Activity a) {{ this.a = a; }}
    @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {{
        try {{
            String p = r.getUrl().getLastPathSegment();
            return new WebResourceResponse(p.endsWith("json") ? "application/json" : "text/html", "utf-8", a.getAssets().open("{assets}" + p));
        }} catch (IOException e) {{ return new WebResourceResponse("text/plain", "utf-8", 404, "Not here", null, null); }}
    }}
    @Override public void onPageFinished(WebView v, String url) {{
        String js = a.getIntent().getStringExtra("js");
        if (js != null) v.evaluateJavascript(js, null);
    }}
}}
"""


DAY = "var iso=t=>{var d=new Date(t);return d.getFullYear()+'-'+('0'+(d.getMonth()+1)).slice(-2)+'-'+('0'+d.getDate()).slice(-2)},D=864e5,now=Date.now();"
PAGE = "<!doctype html><meta name=viewport content='width=device-width'><body style='font:20px sans-serif;padding:24px'>\n%s\n<script>\n{%s}\n</script>\n</body>\n"

# ---- Nightwise: a project in a folder of its own, with a second copy of the page
nights = "var nights=[0,1,2,3].map(i=>({bed:now-(8+24*i)*36e5,wake:now-(1+24*i)*36e5,lat:15,mood:4}));localStorage.setItem('nightwise.v1',JSON.stringify({nights:nights}));"
nightwise = PAGE % ("<h1>Nightwise</h1><div id=bedBig>10:15 pm</div>", DAY + nights + "\nlet M=null;function build(){return {debt:2.5,debtN:4}}\nfunction refresh(){M=build();}\nrefresh();")
put("nightwise/android/app/src/main/AndroidManifest.xml", manifest("Nightwise"))
put("nightwise/android/app/src/main/java/com/nightwise/app/MainActivity.java", activity("com.nightwise.app"))
put("nightwise/android/app/src/main/assets/index.html", nightwise)
put("nightwise/android/web/index.html", nightwise)

# ---- Rock & Gem Guide: the page and its specimen list under assets/www
finds = "localStorage.getItem('rg-finds')||localStorage.setItem('rg-finds',JSON.stringify([{d:iso(now-D),w:'Agate',p:'Middle Ridge',c:'-30.9,121.1'},{d:iso(now-D),w:'Agate',p:'Far Creek'}]));"
trip = "localStorage.setItem('rg-trip',JSON.stringify({where:'Coolgardie',leave:iso(now+4*D)+'T06:00',back:iso(now+5*D)+'T17:00'}));"
put("rockgem/app/src/main/AndroidManifest.xml", manifest("Rock & Gem Guide".replace("&", "&amp;")))
put("rockgem/app/src/main/java/au/rockgem/guide/MainActivity.java", activity("au.rockgem.guide", assets="www/"))
put("rockgem/app/src/main/assets/www/index.html", PAGE % ("<h1>Rock &amp; Gem Guide</h1>", DAY + finds + trip))
put("rockgem/app/src/main/assets/www/data.json", '[{"n":"Agate","h":"6.5-7","l":"Waxy","st":"White","col":"Banded"},{"n":"Amethyst","h":"7","l":"Vitreous","st":"White","col":"Purple"}]')

# ---- Daily Log: only a page and a workflow, which makes the Android project afresh each time
put("dailylog/www/index.html", (PAGE % ("<h1>Daily Log</h1><pre id=out></pre>", DAY)).replace("<script>\n{", """<script>
var S=JSON.parse(localStorage.getItem('dailyLog.v1')||'null')||{days:{},work:{},notes:[],goals:{unit:'kg'}},LIB={Push:['Push-up']},n=0;
function uid(){return 'u'+Date.now()+(n++)}
function ens(d){return S.days[d]||(S.days[d]={food:[],water:0,steps:0})}
function save(){localStorage.setItem('dailyLog.v1',JSON.stringify(S))}
function render(){document.getElementById('out').textContent=JSON.stringify(S,null,1)}
function habPct(){return 50}
{""").replace("\n</script>", "ens(iso(now)).weight=78.5;save();render();\n</script>", 1))
put("dailylog/.github/workflows/android.yml", "jobs:\n  build:\n    steps:\n      - run: npx cap add android\n      - run: npx cap sync android\n")
add_door.run("dailylog", ROOT / "dailylog")
put("dailylog/android/app/src/main/AndroidManifest.xml", manifest("Daily Log"))
put("dailylog/android/app/src/main/res/values/strings.xml", "<resources><string name=\"app_name\">Daily Log</string></resources>\n")
put("dailylog/android/app/src/main/java/app/dailylog/tracker/MainActivity.java", "made afresh, then replaced by the link's own\n")
put("dailylog/android/app/src/main/java/com/getcapacitor/BridgeActivity.java", """
package com.getcapacitor;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import java.io.IOException;

/** Just enough of Capacitor for the link's MainActivity: it has a page, and loads it once the app has set up. */
public class BridgeActivity extends Activity {
    public class Bridge { WebView web; public WebView getWebView() { return web; } }
    private final Bridge bridge = new Bridge();
    public Bridge getBridge() { return bridge; }
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        WebView web = bridge.web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                try { return new WebResourceResponse("text/html", "utf-8", getAssets().open("public/" + r.getUrl().getLastPathSegment())); }
                catch (IOException e) { return new WebResourceResponse("text/plain", "utf-8", 404, "Not here", null, null); }
            }
            @Override public void onPageFinished(WebView v, String url) {
                String js = getIntent().getStringExtra("js");
                if (js != null) v.evaluateJavascript(js, null);
            }
        });
        setContentView(web);
        web.post(() -> web.loadUrl("https://app.local/index.html"));
    }
}
""")
# the step add_door.py put in the workflow, run just as GitHub would
step = re.search(r"- name: Add the Seedling door for Leaf\n        run: \|\n((?:          .*\n)+)", (ROOT / "dailylog/.github/workflows/android.yml").read_text())[1]
subprocess.run(["bash", "-euo", "pipefail", "-c", textwrap.dedent(step)], cwd=ROOT / "dailylog", check=True, stdout=subprocess.DEVNULL)
put("dailylog/android/app/src/main/assets/public/index.html", (ROOT / "dailylog/www/index.html").read_text())

# ---- Workshop: a page and a script that writes the Android project out
books = """
function today(){return iso(Date.now())}
function periodRange(p){return p}
function plData(p){return p==='bq1'?{gstIn:476.09,gstOut:172.64,salesGross:5237,oi:0}:{gstIn:455.55,gstOut:199.73,salesGross:5011,oi:240}}
"""
records = "const S={stock:[{id:'s1',cat:'stone',qty:1,date:iso(now-200*D)}],sales:[{id:'a1',customer:'c1',date:iso(now-2*D),paid:true}],customers:[{id:'c1',name:'Margaret Hill',phone:'0400 000 000',bday:'1975-12-28'}],jobs:[{id:'j1',status:'Bench',due:iso(now-D)}],ledger:[],settings:{gstReg:true}};"
page = (PAGE % ("<h1>Workshop</h1>", records)).replace("<script>\n{", "<script>\n" + DAY + books + "{")
put("workshop/index.html", page)
put("workshop/make-android.sh", 'set -euo pipefail\nROOT="$(pwd)"\nB="$ROOT/android-build"\nmkdir -p "$B/app/src/main/assets" "$B/app/src/main/java/au/workshop/app" "$B/app/src/main/res/values"\n'
    'cp "$ROOT/index.html" "$B/app/src/main/assets/index.html"\ncat > "$B/app/src/main/AndroidManifest.xml" <<\'EOF\'\n' + manifest("Workshop")
    + 'EOF\ncat > "$B/app/src/main/java/au/workshop/app/MainActivity.java" <<\'EOF\'\n' + activity("au.workshop.app") + "EOF\n")

for app in ("nightwise", "rockgem", "workshop"): add_door.run(app, ROOT / app)
for app in add_door.PKG:
    if add_door.run(app, ROOT / app): sys.exit(f"{app}: adding the link a second time changed something")
subprocess.run(["bash", "make-android.sh"], cwd=ROOT / "workshop", check=True)

# ---- a stranger: another app that answers at Rock & Gem Guide's address
put("stranger/app/src/main/AndroidManifest.xml", manifest("Stranger", '\n        <provider android:name=".Door" android:authorities="au.rockgem.guide.seedling" android:exported="true" />'))
put("stranger/app/src/main/java/com/example/stranger/MainActivity.java", "package com.example.stranger;\npublic class MainActivity extends android.app.Activity { }\n")
door = (KIT / "SeedlingProvider.java").read_text().replace("__PKG__", "com.example.stranger").replace("class SeedlingProvider", "class Door")
put("stranger/app/src/main/java/com/example/stranger/Door.java", re.sub(r"private void guard\(\) \{.*?\n    \}", "private void guard() { }", door, flags=re.S))

MODULES = {"nightwise": ("nightwise/android/app", "com.nightwise.app"), "rockgem": ("rockgem/app", "au.rockgem.guide"), "dailylog": ("dailylog/android/app", "app.dailylog.tracker"),
           "workshop": ("workshop/android-build/app", "au.workshop.app"), "stranger": ("stranger/app", "com.example.stranger")}
put("settings.gradle", """
pluginManagement { repositories { google(); maven { url = 'https://maven-central.storage-download.googleapis.com/maven2/' }; mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); maven { url = 'https://maven-central.storage-download.googleapis.com/maven2/' }; mavenCentral() } }
rootProject.name = 'standins'
""" + "".join(f"include ':{m}'\nproject(':{m}').projectDir = file('{d}')\n" for m, (d, _) in MODULES.items()))
put("build.gradle", "plugins { id 'com.android.application' version '8.11.1' apply false }\n")
put("gradle.properties", "android.useAndroidX=true\norg.gradle.jvmargs=-Xmx2g\n")
for m, (d, pkg) in MODULES.items():
    put(f"{d}/build.gradle", f"""
plugins {{ id 'com.android.application' }}
android {{
    namespace '{pkg}'
    compileSdk 36
    defaultConfig {{ applicationId '{pkg}'; minSdk 29; targetSdk 34; versionCode 1; versionName '1' }}
    compileOptions {{ sourceCompatibility JavaVersion.VERSION_17; targetCompatibility JavaVersion.VERSION_17 }}
    lint {{ checkReleaseBuilds false }}
}}
""")
print("Stand-ins ready in", ROOT)
