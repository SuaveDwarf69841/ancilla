# Teach Leaf: a step-by-step guide

This kit trains Leaf's brain (Gemma 4 E2B) on examples of how Leaf should guide you, use its tools and stay honest. You run it once on a free cloud GPU, download one file, and load it into Leaf.

**Privacy:** the training files are made-up examples. Nothing from your phone goes into them, and nothing leaves your phone.

## What you need
- A free Kaggle account (kaggle.com). Verify your phone number in Kaggle settings, which is what unlocks free GPUs.
- These files: `leaf_finetune.ipynb`, `leaf_train.jsonl`, `leaf_eval.jsonl`.
- About an hour, mostly waiting.

## Steps
1. On Kaggle, click **Create → New Notebook**, then **File → Import Notebook** and choose `leaf_finetune.ipynb`.
2. In the right panel, set **Accelerator** to **GPU T4 x2** and **Internet** to **On**.
3. Click **Add Input → Upload**, and upload `leaf_train.jsonl` and `leaf_eval.jsonl` together as one dataset (any name).
4. Press ▶ on each cell from top to bottom, waiting for each to finish. Cell 6 prints a few sample answers so you can see how it talks.
5. When cell 8 finishes, download the `.litertlm` file from `out/leaf-gemma4-e2b/` in the Output panel.
6. Copy it to your phone (USB cable or Quick Share from your own PC).
7. In Leaf open **Settings → Load my trained model** and pick the file. Your memory and data stay as they are, and your original thinking model is kept.

## Good to know
- **Text only.** The trained file can't look at photos. Leaf keeps your original thinking model as well and uses it automatically for photo questions. You can switch the trained model off in Settings at any time.
- **E2B only.** The converter only supports the smaller E2B model today.
- **Experimental.** The converter (`hf-to-litertlm 0.1.3`) is a community tool. If conversion fails, nothing is lost: Leaf keeps working with the model it already has.
- **Free Colab won't convert.** It has about 12 GB of memory and the converter needs about 22 GB. Kaggle gives about 29 GB. Colab Pro with High-RAM also works.

## Changing what Leaf learns
`make_dataset.py` builds the examples. Edit or add examples there, run `python3 make_dataset.py`, and upload the new `.jsonl` files.
