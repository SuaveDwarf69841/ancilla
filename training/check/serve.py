"""Serves a Gemma 4 model file on this computer, so Leaf's tests can ask it real questions. See README.md.

  python3 serve.py model.gguf [port]

POST {"system": "...", "prompt": "...", "temperature": 0.4, "seed": 0} and the reply comes back as plain text.
"""
import json, os, sys
from http.server import BaseHTTPRequestHandler, HTTPServer
from llama_cpp import Llama

llm = Llama(sys.argv[1], n_ctx=4096, n_batch=512, n_threads=int(os.environ.get("THREADS", os.cpu_count() or 4)), swa_full=True, verbose=False)

class Ask(BaseHTTPRequestHandler):
    def do_POST(self):
        q = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        t = q.get("temperature", 0.4)
        out = llm.create_chat_completion(
            [{"role": "system", "content": q["system"]}, {"role": "user", "content": q["prompt"]}],
            max_tokens=q.get("max", 220), temperature=t, seed=q.get("seed", 0),
            top_k=1 if t == 0 else 40, top_p=0.95, min_p=0.0, repeat_penalty=1.0)["choices"][0]["message"]["content"]
        body = (out or "").encode()
        self.send_response(200); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def log_message(self, *a): pass

HTTPServer(("127.0.0.1", int(sys.argv[2]) if len(sys.argv) > 2 else 8099), Ask).serve_forever()
