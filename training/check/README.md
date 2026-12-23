# Ask a real Gemma 4, on a computer

The build server has no thinking model, so ordinary tests can't tell whether a change makes Leaf's replies better or worse.
This lets a computer do it. It sends a real Gemma 4 the same words Leaf sends it on the phone, straight from the app's own code, and scores the answers.

```
pip install llama-cpp-python
bash training/check/get_model.sh e2b                 # about 3 GB
python3 training/check/serve.py e2b.gguf 8099 &
LEAF_MODEL=http://127.0.0.1:8099 LEAF_NAME=e2b LEAF_TIMES=2 bash .github/scripts/gradle.sh :core:testDebugUnitTest --tests '*LiveModelTest' --rerun
cat core/build/live/*.txt
```

Add `LEAF_ONLY=plan,timer` to ask only those questions, by id (or a message by its exact words).


- `selfcheck`: the questions Leaf asks itself on the phone after each update.
- `actions` and `records`: 62 messages that should or shouldn't make Leaf do something, and 33 questions about made-up records.
- `fresh-actions` and `fresh-records`: a second set in other words. If the first set improves and this one doesn't, the wording was only fitted to the first.

Without `LEAF_MODEL` these tests are skipped. All the data is made up.

It is the same family of model, but not the phone's engine or its exact file, so use it to compare two versions of Leaf and trust the phone's own self-check (Leaf tab) for the real score.
