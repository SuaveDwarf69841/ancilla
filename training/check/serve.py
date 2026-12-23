"""Serves a Gemma 4 model file on this computer, so Leaf's tests can ask it real questions. See README.md.

  python3 serve.py gemma-4-E2B-it.litertlm [port]     the phone's own engine and file (pip install litert-lm-api)
  python3 serve.py gemma4-e2b.gguf [port]             the same model through llama.cpp (pip install llama-cpp-python)

POST {"system": "...", "prompt": "...", "temperature": 0.4, "seed": 0} and the reply comes back as plain text.
The settings match Ai.generate() on the phone; temperature 0 means the likeliest word every time.
"""
import json, os, sys
from http.server import BaseHTTPRequestHandler, HTTPServer

THREADS = int(os.environ.get("THREADS", os.cpu_count() or 4))

def phone_engine(path):
    from litert_lm import Backend, Engine, SamplerConfig
    engine = Engine(path, backend=Backend.CPU(thread_count=THREADS), max_num_tokens=4096)
    def reply(system, prompt, t, seed):
        sampler = SamplerConfig(top_k=1, top_p=1.0, temperature=1.0, seed=0) if t == 0 else SamplerConfig(top_k=40, top_p=0.95, temperature=t, seed=seed)
        with engine.create_conversation(system_message=system, sampler_config=sampler) as chat:
            m = chat.send_message(prompt)
        text = m.get("content", "")
        return text if isinstance(text, str) else "".join(p.get("text", "") for p in text)
    return reply

def llama_cpp(path):
    from llama_cpp import Llama
    llm = Llama(path, n_ctx=4096, n_batch=512, n_threads=THREADS, swa_full=True, verbose=False)
    def reply(system, prompt, t, seed):
        return llm.create_chat_completion(
            [{"role": "system", "content": system}, {"role": "user", "content": prompt}], max_tokens=300, temperature=t, seed=seed,
            top_k=1 if t == 0 else 40, top_p=0.95, min_p=0.0, repeat_penalty=1.0)["choices"][0]["message"]["content"] or ""
    return reply

REPLY = (phone_engine if sys.argv[1].endswith(".litertlm") else llama_cpp)(sys.argv[1])

class Ask(BaseHTTPRequestHandler):
    def do_POST(self):
        q = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        body = REPLY(q["system"], q["prompt"], q.get("temperature", 0.4), q.get("seed", 0)).encode()
        self.send_response(200); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def log_message(self, *a): pass

print("ready", flush=True)
HTTPServer(("127.0.0.1", int(sys.argv[2]) if len(sys.argv) > 2 else 8099), Ask).serve_forever()
