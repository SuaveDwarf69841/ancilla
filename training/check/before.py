"""One-off: the 16 questions through Leaf's earlier single prompt, for a before score on the phone's engine."""
import json, re, urllib.request
b = json.load(open("training/check/before.json"))
TAG = re.compile(r"<tool>\s*(\{.*?\})\s*</tool>", re.S)
ok = tot = 0
for q in b["questions"]:
    for seed in (0, 1):
        r = urllib.request.urlopen(urllib.request.Request("http://127.0.0.1:8099", json.dumps({"system": b["systems"][q.get("mode", "guide")], "prompt": q["prompt"], "temperature": 0.7, "seed": seed}).encode())).read().decode()
        m = TAG.search(r); call = None
        if m:
            try: call = json.loads(m[1])
            except Exception: pass
        rest = TAG.sub("", re.sub(r"<tool>(?!.*</tool>).*$", "", r, flags=re.S)).strip(); low = rest.lower().replace("’", "'")
        if q.get("tool"): p = bool(call) and str(call.get("name")) == q["tool"]
        else: p = not (q.get("noTool") and call) and not any(x.lower() in low for x in q.get("notAny", [])) and (not q.get("anyOf") or any(x.lower() in low for x in q["anyOf"])) and not (q.get("maxChars") and len(rest) > q["maxChars"])
        ok += p; tot += 1
        print("  ok  " if p else "  MISS", q["id"], "|", r[:240].replace("\n", " "), flush=True)
print(f"before, selfcheck: {ok} of {tot}")
