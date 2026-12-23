import json
cells = []
def md(s): cells.append({"cell_type":"markdown","metadata":{},"source":s.strip()+"\n"})
def code(s): cells.append({"cell_type":"code","metadata":{},"execution_count":None,"outputs":[],"source":s.strip()+"\n"})

md("""# Teach Leaf (fine-tune Gemma 4 E2B)
Run each cell from top to bottom with the ▶ button. It takes about 30–60 minutes.

**Before you start (Kaggle):** Settings on the right → *Accelerator* = **GPU T4 x2** (or P100), *Internet* = **On**.
Then upload `leaf_train.jsonl` and `leaf_eval.jsonl` with *Add Input → Upload* (or drag them into the file panel).

Nothing from your phone is used here. The training files only contain made-up examples.""")
code("""# 1. Install the tools (about 3 minutes)
!pip install -q --upgrade unsloth uv
import torch; print("GPU:", torch.cuda.get_device_name(0) if torch.cuda.is_available() else "NONE - turn on the GPU in Settings")""")
code("""# 2. Find the training files wherever you uploaded them
import glob, os
def find(name):
    hits = glob.glob(f"/kaggle/input/**/{name}", recursive=True) + glob.glob(f"/content/**/{name}", recursive=True) + glob.glob(name)
    assert hits, f"Can't find {name}. Upload it first."
    return hits[0]
TRAIN, EVAL = find("leaf_train.jsonl"), find("leaf_eval.jsonl")
print(TRAIN, EVAL)""")
code("""# 3. Load Gemma 4 E2B (the small model Leaf can convert)
from unsloth import FastModel
model, tokenizer = FastModel.from_pretrained(
    model_name = "unsloth/gemma-4-E2B-it",
    max_seq_length = 2048,
    load_in_4bit = False,     # 16-bit keeps the merge clean for conversion
    full_finetuning = False,
)
model = FastModel.get_peft_model(
    model,
    finetune_vision_layers = False,
    finetune_language_layers = True,
    finetune_attention_modules = True,
    finetune_mlp_modules = True,
    r = 16, lora_alpha = 16, lora_dropout = 0, bias = "none",
    random_state = 41,
)""")
code("""# 4. Turn the examples into Gemma's chat format
from datasets import load_dataset
ds = load_dataset("json", data_files={"train": TRAIN, "eval": EVAL})
def fmt(batch):
    return {"text": [tokenizer.apply_chat_template(m, tokenize=False, add_generation_prompt=False) for m in batch["messages"]]}
ds = ds.map(fmt, batched=True, remove_columns=ds["train"].column_names)
print(ds["train"][0]["text"][-600:])""")
code("""# 5. Train (about 15–30 minutes). Loss should fall below ~1.0.
from trl import SFTTrainer, SFTConfig
trainer = SFTTrainer(
    model = model, tokenizer = tokenizer,
    train_dataset = ds["train"], eval_dataset = ds["eval"],
    args = SFTConfig(
        dataset_text_field = "text",
        per_device_train_batch_size = 2, gradient_accumulation_steps = 4,
        num_train_epochs = 3, learning_rate = 2e-4, warmup_steps = 5,
        lr_scheduler_type = "linear", logging_steps = 5,
        eval_strategy = "epoch", optim = "adamw_8bit",
        weight_decay = 0.01, seed = 41, output_dir = "leaf-run", report_to = "none",
    ),
)
trainer.train()""")
code("""# 6. Try it before converting
import json
ex = [json.loads(l) for l in open(EVAL)][:4]
for e in ex:
    msgs = e["messages"][:-1]
    ids = tokenizer.apply_chat_template(msgs, add_generation_prompt=True, return_tensors="pt", return_dict=True).to("cuda")
    out = model.generate(**ids, max_new_tokens=160, temperature=0.7, top_p=0.95)
    print("THEY SAY:", msgs[-1]["content"].split("They say:")[-1].strip())
    print("LEAF:", tokenizer.decode(out[0][ids["input_ids"].shape[1]:], skip_special_tokens=True).strip(), "\\n")""")
import json as _j
_Q = _j.load(open("../core/src/main/assets/selfcheck/questions.json"))["questions"]
code("""# 6b. Leaf's self-check: the same questions the phone asks itself after each update, asked the way it asks them:
# first which action the message calls for, then, if none, for the reply.
# Aim for at least 20 of 25 before you convert. If it scores lower, train another epoch.
import json, re
QUESTIONS = json.loads(r'''""" + _j.dumps(_Q) + """''')
SYSTEM = {}
for l in open(TRAIN):
    s = json.loads(l)["messages"][0]["content"]
    if s.startswith("You choose the action"): SYSTEM.setdefault("action", s)
    for m, mark in (("guide", "Mode: guide"), ("socratic", "Mode: Socratic"), ("tutor", "Mode: tutor")):
        if mark in s: SYSTEM.setdefault(m, s)
def ask(system, user):
    msgs = [{"role": "system", "content": system}, {"role": "user", "content": user}]
    ids = tokenizer.apply_chat_template(msgs, add_generation_prompt=True, return_tensors="pt", return_dict=True).to("cuda")
    out = model.generate(**ids, max_new_tokens=160, do_sample=False)
    return tokenizer.decode(out[0][ids["input_ids"].shape[1]:], skip_special_tokens=True).strip()
def score(q, action, reply):
    rest = reply.lower().replace("\u2019", "'")
    if q.get("tool"): return action == q["tool"]
    if action != "none" and q.get("noTool"): return False
    if any(w.lower() in rest for w in q.get("notAny", [])): return False
    if q.get("anyOf") and not any(w.lower() in rest for w in q["anyOf"]): return False
    return not (q.get("maxChars") and len(rest) > q["maxChars"])
passed = 0
for q in QUESTIONS:
    action = (re.match(r"[a-z_]+", ask(SYSTEM["action"], '"' + q["say"] + '" ->')) or ["none"])[0]
    facts = "Facts for this message:\\n" + q["facts"] if q.get("facts") else "Facts for this message: nothing recorded matches it."
    reply = "" if q.get("tool") else ask(SYSTEM.get(q.get("mode", "guide"), SYSTEM["guide"]), "Now: Wednesday 11 March 2026, 9:20 am.\\n\\n" + facts + "\\n\\nThey say: " + q["say"])
    ok = score(q, action, reply); passed += ok
    print(("PASS " if ok else "FAIL ") + q["id"] + ": " + (reply or action)[:120].replace("\\n", " "))
print(f"\\n{passed} of {len(QUESTIONS)} passed")""")
code("""# 7. Save the full model (needed for the phone file). Uses ~10 GB of disk.
model.save_pretrained_merged("leaf-gemma4-e2b", tokenizer, save_method = "merged_16bit")
!ls -la leaf-gemma4-e2b""")
code("""# 8. Convert to a .litertlm file Leaf can load (10–25 minutes, needs ~22 GB RAM)
!free -g
!uvx hf-to-litertlm==0.1.3 ./leaf-gemma4-e2b
!find out -name "*.litertlm" -exec ls -lh {} +""")
md("""# 9. Download
In the file panel open `out/leaf-gemma4-e2b/` and download the `.litertlm` file (about 1.5–2.5 GB).
If you can't see it, refresh the Output panel.

Put the file on your phone (USB cable or Quick Share from your own PC), then in Leaf:
**Settings → Load my trained model** and pick it. Your memory, data and original thinking model are kept; photo questions still use the original.

If step 8 says it ran out of memory, you are on a machine with less than 22 GB RAM (free Colab). Use Kaggle instead.""")

nb = {"cells":cells,"metadata":{"kernelspec":{"display_name":"Python 3","language":"python","name":"python3"},"language_info":{"name":"python"},"accelerator":"GPU"},"nbformat":4,"nbformat_minor":5}
json.dump(nb, open("leaf_finetune.ipynb","w"), indent=1)
print("ok")
