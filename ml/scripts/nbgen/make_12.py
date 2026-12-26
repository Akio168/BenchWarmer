"""Generates ml/notebooks/12_train_shot_court_v4.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 12 – Fine-tune the SHOT detector on the court pictures of 2026-12-26 ("ballrim_court_v4")

On 2026-12-26 the v1 detector often did not see a small ball in flight (far corner, white wall), so shots were missed. This notebook starts from the
**v1 weights** and trains a little more on your **666 reviewed pictures** plus the public data, then compares old and new on whole shots held out from
training (`val_*`), at the app's own threshold.

Before you start
1. Upload `ml/data/bw_shot_v4_reviewed.zip` (about 40 MB) to Drive `MyDrive/BenchWarmer/datasets/`.
2. Runtime -> Change runtime type -> **T4 GPU**. Then Run all. Re-runnable: resumes from Drive, finished steps are skipped. About 30-60 min.
""")

code(r"""
# 1. GPU, Drive, paths.
!nvidia-smi --query-gpu=name,memory.total --format=csv
from google.colab import drive
drive.mount('/content/drive')
import os, glob, shutil, random, csv
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
PUBLIC_ZIP = f'{DRIVE_ROOT}/datasets/bw_ballrim_v1.zip'
OWN_ZIP    = f'{DRIVE_ROOT}/datasets/bw_shot_v4_reviewed.zip'
V1_BEST    = f'{DRIVE_ROOT}/runs/yolo26n_320_ballrim_v1/weights/best.pt'
TAG        = 'ballrim_court_v4'          # the app picks the ball/rim labels from "ballrim", and this name sorts before "ballrim_v1"
RUN_NAME   = f'yolo26n_320_{TAG}'
RUNS_DIR   = f'{DRIVE_ROOT}/runs'
OUT_DIR    = f'{DRIVE_ROOT}/models/{TAG}'
os.makedirs(OUT_DIR, exist_ok=True)
for f in (PUBLIC_ZIP, OWN_ZIP, V1_BEST):
    assert os.path.exists(f), f'missing on Drive: {f}'
""")

code(r"""
# 2. Install Ultralytics, unzip both datasets to the fast local disk.
%pip install -q -U ultralytics
import yaml
PUB, OWN = '/content/public', '/content/own'
if not os.path.exists(f'{PUB}/data.yaml'):
    shutil.unpack_archive(PUBLIC_ZIP, PUB)
if not os.path.isdir(OWN):
    shutil.unpack_archive(OWN_ZIP, OWN)
pub = yaml.safe_load(open(f'{PUB}/data.yaml'))
names = pub['names'].values() if isinstance(pub['names'], dict) else pub['names']
assert list(names) == ['ball', 'rim'], 'class order must be ball, rim'
""")

code(r"""
# 3. Build ONE dataset. Own pictures are split by file name (val_ = whole held-out shots) and the training ones repeated REPEAT times.
REPEAT = 4
D = '/content/merged'
shutil.rmtree(D, ignore_errors=True)
for p in ('images/train', 'labels/train', 'images/val', 'labels/val', 'images/own_val', 'labels/own_val'):
    os.makedirs(f'{D}/{p}', exist_ok=True)
for s in ('train', 'val'):
    for f in os.listdir(f'{PUB}/images/{s}'):
        os.symlink(f'{PUB}/images/{s}/{f}', f'{D}/images/{s}/pub_{f}')
        lab = f'{PUB}/labels/{s}/{os.path.splitext(f)[0]}.txt'
        if os.path.exists(lab): os.symlink(lab, f'{D}/labels/{s}/pub_{os.path.splitext(f)[0]}.txt')
flat = f'{OWN}/review'
n = {'train': 0, 'val': 0}
for jpg in sorted(glob.glob(f'{flat}/*.jpg')):
    stem = os.path.basename(jpg)[:-4]
    split = stem.split('_')[0]
    lab = f'{flat}/{stem}.txt'
    if split == 'val':
        shutil.copy(jpg, f'{D}/images/own_val/{stem}.jpg'); shutil.copy(lab, f'{D}/labels/own_val/{stem}.txt')
    else:
        for r in range(REPEAT):
            shutil.copy(jpg, f'{D}/images/train/own{r}_{stem}.jpg'); shutil.copy(lab, f'{D}/labels/train/own{r}_{stem}.txt')
    n[split] += 1
print('own pictures:', n)
assert n['train'] > 0 and n['val'] > 0
open(f'{D}/data.yaml', 'w').write(f'path: {D}\ntrain: images/train\nval: [images/val, images/own_val]\nnames:\n  0: ball\n  1: rim\n')
open(f'{D}/own_val.yaml', 'w').write(f'path: {D}\ntrain: images/own_val\nval: images/own_val\nnames:\n  0: ball\n  1: rim\n')
open(f'{D}/public_test.yaml', 'w').write(f'path: {PUB}\ntrain: images/test\nval: images/test\ntest: images/test\nnames:\n  0: ball\n  1: rim\n')
""")

code(r"""
# 4. Fine-tune from v1 with a low learning rate (add our court, do not forget the rest). Resumes after a disconnect.
from ultralytics import YOLO
IMGSZ, EPOCHS, PATIENCE, BATCH = 320, 50, 15, 64
run_dir = f'{RUNS_DIR}/{RUN_NAME}'
last, done = f'{run_dir}/weights/last.pt', f'{run_dir}/DONE'
NEW_BEST = f'{run_dir}/weights/best.pt'
if os.path.exists(done):
    print('already trained - skipping (delete', done, 'to train again)')
elif os.path.exists(last):
    print('resuming from', last)
    try: YOLO(last).train(resume=True)
    except AssertionError as e:
        if 'nothing to resume' not in str(e).lower(): raise
else:
    YOLO(V1_BEST).train(data=f'{D}/data.yaml', imgsz=IMGSZ, epochs=EPOCHS, patience=PATIENCE, batch=BATCH,
                        optimizer='SGD', lr0=0.002, lrf=0.1, warmup_epochs=1, project=RUNS_DIR, name=RUN_NAME, exist_ok=True,
                        cache='ram', plots=True)
open(done, 'w').write('finished\n')
""")

code(r"""
# 5. Standard scores, v1 vs new on the same pictures. PASTE THIS TABLE to Claude.
import pandas as pd
rows = []
for name, path in (('v1', V1_BEST), ('court_v4', NEW_BEST)):
    m = YOLO(path)
    for setname, yml, split in (('held-out court shots', f'{D}/own_val.yaml', 'val'), ('public test', f'{D}/public_test.yaml', 'test')):
        r = m.val(data=yml, imgsz=IMGSZ, split=split, plots=False, verbose=False)
        for i, cls in r.names.items():
            rows.append(dict(model=name, set=setname, cls=cls, mAP50=round(float(r.box.ap50[i]), 3),
                             precision=round(float(r.box.p[i]), 3), recall=round(float(r.box.r[i]), 3)))
print(pd.DataFrame(rows).to_string(index=False))
""")

code(r"""
# 6. THE MAIN RESULT - what the app will see on the held-out shots, at its own scores (0.35 = kept, 0.45 = can start a track).
#    found = the labelled ball has a detection on it (IoU >= 0.3); wrong = detections that are on no labelled ball. PASTE THIS TABLE too.
import cv2
category = {r['file'][:-4]: r['category'] for r in csv.DictReader(open(f'{flat}/manifest.csv'))}

def iou(a, b):
    ix = max(0, min(a[2], b[2]) - max(a[0], b[0])); iy = max(0, min(a[3], b[3]) - max(a[1], b[1])); inter = ix * iy
    return inter / ((a[2]-a[0])*(a[3]-a[1]) + (b[2]-b[0])*(b[3]-b[1]) - inter + 1e-9)

def app_view(weights):
    m, out = YOLO(weights, task='detect'), []
    for jpg in sorted(glob.glob(f'{D}/images/own_val/*.jpg')):
        stem = os.path.basename(jpg)[:-4]
        h, w = cv2.imread(jpg).shape[:2]
        gt = []
        for l in open(f'{D}/labels/own_val/{stem}.txt').read().split('\n'):
            p = l.split()
            if p and p[0] == '0':
                x, y, bw, bh = map(float, p[1:])
                gt.append(((x-bw/2)*w, (y-bh/2)*h, (x+bw/2)*w, (y+bh/2)*h))
        pred = [(float(b.conf), b.xyxy[0].tolist()) for b in m.predict(jpg, imgsz=IMGSZ, conf=0.35, verbose=False)[0].boxes if int(b.cls) == 0]
        out.append((category.get(stem, '?'), gt, pred))
    return out

def summary(name, view):
    rows = []
    for thr in (0.35, 0.45):
        for cat in ('all', 'missed', 'rim', 'approach', 'other', 'empty'):
            sel = [(g, [b for c, b in p if c >= thr]) for k, g, p in view if cat in ('all', k)]
            balls = sum(bool(g) for g, _ in sel)
            found = sum(any(iou(a, b) >= 0.3 for a in g for b in p) for g, p in sel if g)
            wrong = sum(all(iou(a, b) < 0.3 for a in g) for g, p in sel for b in p)
            rows.append(dict(model=name, score=thr, pictures=cat, n=len(sel), balls=balls, found=found,
                             found_pct=round(100 * found / balls) if balls else None, wrong=wrong))
    return rows

print(pd.DataFrame(summary('v1', app_view(V1_BEST)) + summary('court_v4', app_view(NEW_BEST))).to_string(index=False))
""")

code(r"""
# 7. Look at both models on held-out pictures (red = v1, green = new).
from google.colab.patches import cv2_imshow
import numpy as np
random.seed(5)
old, new = YOLO(V1_BEST), YOLO(NEW_BEST)
files = sorted(glob.glob(f'{D}/images/own_val/*.jpg'))
tiles = []
for f in random.sample(files, min(12, len(files))):
    img = cv2.imread(f)
    for m, colour, grow in ((old, (0, 0, 255), 6), (new, (0, 255, 0), 2)):
        for b in m.predict(f, imgsz=IMGSZ, conf=0.35, verbose=False)[0].boxes:
            x1, y1, x2, y2 = [int(v) for v in b.xyxy[0]]
            cv2.rectangle(img, (x1 - grow, y1 - grow), (x2 + grow, y2 + grow), colour, 2)
    tiles.append(img)
while len(tiles) % 3: tiles.append(np.zeros_like(tiles[0]))
cv2_imshow(np.vstack([np.hstack(tiles[i:i + 3]) for i in range(0, len(tiles), 3)]))
""")

code(r"""
# 8. INT8 export for the phone, then the same checks on the exported file. PASTE the two tables.
target = f'{OUT_DIR}/yolo26n_320_{TAG}_int8.tflite'
if os.path.exists(target):
    print('skip (already exported):', target)
else:
    mm = YOLO(NEW_BEST)
    try:
        path = mm.export(format='litert', imgsz=320, quantize=8, data=f'{D}/data.yaml')
    except Exception as e:
        print(f'format=litert failed ({e!r}); trying format=tflite')
        path = mm.export(format='tflite', imgsz=320, int8=True, data=f'{D}/data.yaml')
    shutil.copy(path, target); print('saved', target)
rows = []
for setname, yml, split in (('held-out court shots', f'{D}/own_val.yaml', 'val'), ('public test', f'{D}/public_test.yaml', 'test')):
    r = YOLO(target, task='detect').val(data=yml, imgsz=320, split=split, batch=1, plots=False, verbose=False)
    for i, cls in r.names.items():
        rows.append(dict(set=setname, cls=cls, mAP50=round(float(r.box.ap50[i]), 3), recall=round(float(r.box.r[i]), 3)))
print(pd.DataFrame(rows).to_string(index=False))
print(pd.DataFrame(summary('court_v4 INT8', app_view(target))).to_string(index=False))
""")

md(r"""
## Next
Paste the tables from **steps 5, 6 and 8** to Claude Code.

Pass criteria: in step 6 the new model finds clearly more balls than v1 on `missed`, `rim` and `approach` without many more `wrong` ones; public-test
**ball mAP50 >= 0.80** (v1: 0.832), rim >= 0.98; the INT8 file is close to the full model.

Keep in mind: the held-out shots are from the same court, day and clothes as the training pictures, so they flatter the new model. The honest test is the
next court session.
""")

nb = {"cells": cells,
      "metadata": {"accelerator": "GPU", "colab": {"provenance": [], "gpuType": "T4"},
                   "kernelspec": {"display_name": "Python 3", "name": "python3"},
                   "language_info": {"name": "python"}},
      "nbformat": 4, "nbformat_minor": 0}
for c in nb["cells"]:
    lines = c["source"].split("\n")
    c["source"] = [l + "\n" for l in lines[:-1]] + [lines[-1]]
json.dump(nb, open(sys.argv[1], "w", encoding="utf-8"), indent=1, ensure_ascii=False)
print("wrote", sys.argv[1], len(cells), "cells")
