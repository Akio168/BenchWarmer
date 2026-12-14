"""Generates ml/notebooks/11_train_dribble_v1.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 11 – Fine-tune the ball detector for DRIBBLING ("ballrim_dribble_v1")

In the dribble rounds of 2026-12-14 (phone ~3 m away, front camera) the v1 detector found the motion-blurred ball in only 23-36 % of the frames, so the
dribble counter saw 9 of ~95 real dribbles. This notebook starts from the **v1 weights** and trains a little more on **your dribble pictures** (blurred balls
included) plus a **small slice of the public data**, so the model keeps what it knows about sharp and small balls.

Own data, in order of preference (Drive, `MyDrive/BenchWarmer/datasets/`):
1. `bw_dribble_v1_reviewed.zip` - YOUR corrected labels (Roboflow / CVAT YOLO export of `bw_dribble_v1_review.zip`). The only one that gives a trustworthy number.
2. `bw_dribble_v1_review.zip` - the pre-labels only (colour finder / YOLO). **SAFE MODE**: pictures without a ball box are left out of training and the
   validation numbers are NOT meaningful (the pre-labels only repeat what the colour finder saw).

Split (by file name, set by the prepare script): `train_*` = rounds 184736 / 184902 / 184929 / 185008 (270 pictures), `val_*` = the whole 60 s round 185058 (100 pictures).
Neighbouring frames of one round never sit on both sides.

Before you start: Runtime -> Change runtime type -> **T4 GPU**. Then Run all. Re-runnable: resumes from Drive, finished steps are skipped. About 15-30 min.
The result is a model for the **dribble screen only** (the shot tracker never loads files with `_dribble_` in the name).
""")

code(r"""
# 1. GPU, Drive, paths.
!nvidia-smi --query-gpu=name,memory.total --format=csv
from google.colab import drive
drive.mount('/content/drive')
import os, glob, shutil, random
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
PUBLIC_ZIP = f'{DRIVE_ROOT}/datasets/bw_ballrim_v1.zip'
V1_BEST    = f'{DRIVE_ROOT}/runs/yolo26n_320_ballrim_v1/weights/best.pt'
TAG        = 'ballrim_dribble_v1'                     # the file name must contain "ballrim" (labels) and "_dribble_" (the app picks it for the dribble screen only)
RUN_NAME   = f'yolo26n_320_{TAG}'
RUNS_DIR   = f'{DRIVE_ROOT}/runs'
OUT_DIR    = f'{DRIVE_ROOT}/models/{TAG}'
os.makedirs(OUT_DIR, exist_ok=True)
OWN_ZIP, REVIEWED = None, False
for z in ('bw_dribble_v1_reviewed.zip', 'bw_dribble_v1_review.zip'):
    if os.path.exists(f'{DRIVE_ROOT}/datasets/{z}'):
        OWN_ZIP, REVIEWED = f'{DRIVE_ROOT}/datasets/{z}', z == 'bw_dribble_v1_reviewed.zip'
        break
assert OWN_ZIP, 'no dribble zip on Drive (see the text at the top)'
assert os.path.exists(PUBLIC_ZIP) and os.path.exists(V1_BEST), 'public dataset zip or v1 weights missing on Drive'
print('own data:', OWN_ZIP)
if REVIEWED:
    print('REVIEWED labels - the validation numbers below are meaningful.')
else:
    print('!! SAFE MODE: unreviewed pre-labels. Only pictures with a ball box are used and the validation numbers are NOT meaningful.')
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
print('public pictures:', {s: len(os.listdir(f'{PUB}/images/{s}')) for s in ('train', 'val', 'test')})
print('own zip files:', sum(len(f) for _, _, f in os.walk(OWN)))
""")

code(r"""
# 3. Build ONE dataset in YOLO layout.
#    - own pictures: found anywhere in the unzipped folder (flat review/ folder or a Roboflow/CVAT export with train/valid/test sub-folders);
#      split by the FILE NAME prefix: val_ -> validation round, train_ -> training (Roboflow adds a suffix like _jpg.rf.<hash>, the prefix stays).
#    - the label file is the .txt with the same stem next to the picture, or in the sibling labels/ folder. Only class "ball" is kept (class 0).
#    - own training pictures are repeated REPEAT times; the public set is only a small slice (it just keeps v1's knowledge of sharp / small balls).
REPEAT, PUBLIC_TRAIN, PUBLIC_VAL = 4, 1500, 300
random.seed(11)
ball_id = 0
for yml in glob.glob(f'{OWN}/**/data.yaml', recursive=True):                 # a Roboflow export may number the classes differently
    own_names = yaml.safe_load(open(yml))['names']
    own_names = list(own_names.values()) if isinstance(own_names, dict) else list(own_names)
    if 'ball' in own_names: ball_id = own_names.index('ball')
    print('own classes:', own_names, '-> ball id', ball_id)

def find_label(jpg):
    stem = os.path.splitext(os.path.basename(jpg))[0]
    for cand in (os.path.splitext(jpg)[0] + '.txt', jpg.replace('/images/', '/labels/').rsplit('.', 1)[0] + '.txt'):
        if os.path.exists(cand): return cand
    return None

def ball_only(path):
    out = []
    for line in (open(path).read().split('\n') if path else []):
        p = line.split()
        if len(p) >= 5 and int(float(p[0])) == ball_id: out.append('0 ' + ' '.join(p[1:5]))
    return out

D = '/content/merged'
shutil.rmtree(D, ignore_errors=True)
for p in ('images/train', 'labels/train', 'images/val', 'labels/val', 'images/own_val', 'labels/own_val'):
    os.makedirs(f'{D}/{p}', exist_ok=True)
def add_public(split, n, dst):
    files = sorted(os.listdir(f'{PUB}/images/{split}')); random.shuffle(files)
    for f in files[:n]:
        os.symlink(f'{PUB}/images/{split}/{f}', f'{D}/images/{dst}/pub_{f}')
        lab = f'{PUB}/labels/{split}/{os.path.splitext(f)[0]}.txt'
        if os.path.exists(lab): os.symlink(lab, f'{D}/labels/{dst}/pub_{os.path.splitext(f)[0]}.txt')
add_public('train', PUBLIC_TRAIN, 'train'); add_public('val', PUBLIC_VAL, 'val')

n_tr = n_va = skipped = unknown = with_ball_val = 0
for jpg in sorted(glob.glob(f'{OWN}/**/*.jpg', recursive=True) + glob.glob(f'{OWN}/**/*.jpeg', recursive=True)):
    base = os.path.basename(jpg)
    stem = os.path.splitext(base)[0]
    boxes = ball_only(find_label(jpg))
    if base.startswith('val_'):
        if not REVIEWED and not boxes: continue                         # safe mode: do not count balls nobody labelled
        shutil.copy(jpg, f'{D}/images/own_val/{stem}.jpg'); open(f'{D}/labels/own_val/{stem}.txt', 'w').write('\n'.join(boxes)); n_va += 1
        with_ball_val += bool(boxes)
    elif base.startswith('train_'):
        if not REVIEWED and not boxes:
            skipped += 1; continue                                       # unreviewed + no ball box = maybe an unlabelled ball: leave it out
        for r in range(REPEAT):
            shutil.copy(jpg, f'{D}/images/train/own{r}_{stem}.jpg'); open(f'{D}/labels/train/own{r}_{stem}.txt', 'w').write('\n'.join(boxes))
        n_tr += 1
    else:
        unknown += 1
print(f'own train pictures: {n_tr} (x{REPEAT}); left out (no ball box, safe mode): {skipped}; own validation pictures: {n_va} ({with_ball_val} with a ball box); name not train_/val_: {unknown}')
assert n_tr > 0 and n_va > 0, 'no own pictures found - check the zip layout'
open(f'{D}/data.yaml', 'w').write(f'path: {D}\ntrain: images/train\nval: [images/val, images/own_val]\nnames:\n  0: ball\n  1: rim\n')
open(f'{D}/own_val.yaml', 'w').write(f'path: {D}\ntrain: images/own_val\nval: images/own_val\nnames:\n  0: ball\n  1: rim\n')
open(f'{D}/public_test.yaml', 'w').write(f'path: {PUB}\ntrain: images/test\nval: images/test\ntest: images/test\nnames:\n  0: ball\n  1: rim\n')
""")

code(r"""
# 4. Fine-tune from v1. Low learning rate: ADD blurred dribble balls, do not forget the rest. Resumes after a disconnect.
from ultralytics import YOLO
IMGSZ, EPOCHS, PATIENCE, BATCH = 320, 50, 15, 64
run_dir = f'{RUNS_DIR}/{RUN_NAME}'
last, done = f'{run_dir}/weights/last.pt', f'{run_dir}/DONE'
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
print('weights:', f'{run_dir}/weights/best.pt')
""")

code(r"""
# 5. THE RESULT - paste this table to Claude. v1 vs the new model on the SAME sets, ball and rim separately.
#    (a) held-out dribble round (val_*, the whole 60 s round): the pass criterion is the BALL recall here.
#    (b) public test set (637 pictures): reported; it only matters if this model is ever used for shots (ball mAP50 >= 0.80 then).
import pandas as pd
rows = []
for name, path in (('v1', V1_BEST), ('dribble_v1', f'{RUNS_DIR}/{RUN_NAME}/weights/best.pt')):
    m = YOLO(path)
    for setname, yml, split in (('dribble round (held out)', f'{D}/own_val.yaml', 'val'), ('public test', f'{D}/public_test.yaml', 'test')):
        r = m.val(data=yml, imgsz=IMGSZ, split=split, plots=False, verbose=False)
        for i, cls in r.names.items():
            if setname.startswith('dribble') and cls == 'rim': continue          # no rims in front-camera dribble pictures
            rows.append(dict(model=name, set=setname, cls=cls, mAP50=round(float(r.box.ap50[i]), 3),
                             precision=round(float(r.box.p[i]), 3), recall=round(float(r.box.r[i]), 3)))
table = pd.DataFrame(rows)
print(table.to_string(index=False))
print('\nlabels reviewed by a human:', REVIEWED)
if not REVIEWED:
    print('!! SAFE MODE: the dribble-round numbers only count balls the colour finder already marked - do NOT judge the model on them.')
table.to_csv(f'{run_dir}/dribble_vs_public_metrics.csv', index=False)
""")

code(r"""
# 6. What the app will actually see: the share of dribble-round pictures WITH a labelled ball where the model draws a box on it at the app's own
#    threshold (score >= 0.30, box overlaps the label with IoU >= 0.3). This is the number that drives the dribble counter.
import numpy as np
def iou(a, b):
    ix = max(0, min(a[2], b[2]) - max(a[0], b[0])); iy = max(0, min(a[3], b[3]) - max(a[1], b[1])); inter = ix * iy
    return inter / ((a[2]-a[0])*(a[3]-a[1]) + (b[2]-b[0])*(b[3]-b[1]) - inter + 1e-9)
import cv2
def app_recall(weights, thr=0.30):
    m, hit, tot = YOLO(weights), 0, 0
    for jpg in sorted(glob.glob(f'{D}/images/own_val/*.jpg')):
        lab = [l.split() for l in open(jpg.replace('/images/', '/labels/')[:-4] + '.txt').read().split('\n') if l.strip()]
        if not lab: continue
        h, w = cv2.imread(jpg).shape[:2]
        gt = [((float(x)-float(bw)/2)*w, (float(y)-float(bh)/2)*h, (float(x)+float(bw)/2)*w, (float(y)+float(bh)/2)*h) for _, x, y, bw, bh in lab]
        pr = [b.xyxy[0].tolist() for b in m.predict(jpg, imgsz=IMGSZ, conf=thr, verbose=False)[0].boxes if int(b.cls) == 0]
        tot += 1; hit += any(iou(g, p) >= 0.3 for g in gt for p in pr)
    return hit, tot
for name, path in (('v1', V1_BEST), ('dribble_v1', f'{RUNS_DIR}/{RUN_NAME}/weights/best.pt')):
    hit, tot = app_recall(path)
    print(f'{name:11s}: ball found on {hit}/{tot} labelled dribble pictures ({100*hit/max(1,tot):.0f} %) at score >= 0.30')
""")

code(r"""
# 7. Look at the new model on a few held-out dribble pictures (red = ball found, score printed). Are the blurred balls found?
from google.colab.patches import cv2_imshow
random.seed(5)
m = YOLO(f'{RUNS_DIR}/{RUN_NAME}/weights/best.pt')
files = sorted(glob.glob(f'{D}/images/own_val/*.jpg'))
tiles = []
for f in random.sample(files, min(12, len(files))):
    img = cv2.imread(f)
    for b in m.predict(f, imgsz=IMGSZ, conf=0.30, verbose=False)[0].boxes:
        x1, y1, x2, y2 = [int(v) for v in b.xyxy[0]]
        cv2.rectangle(img, (x1, y1), (x2, y2), (0, 0, 255), 3); cv2.putText(img, '%.2f' % float(b.conf), (x1, max(14, y1 - 4)), cv2.FONT_HERSHEY_SIMPLEX, 0.7, (0, 0, 255), 2)
    tiles.append(cv2.resize(img, (480, 360)))
while len(tiles) % 4: tiles.append(np.zeros((360, 480, 3), np.uint8))
cv2_imshow(np.vstack([np.hstack(tiles[i:i + 4]) for i in range(0, len(tiles), 4)]))
""")

code(r"""
# 8. INT8 export for the phone (same recipe as 03_export; calibration pictures = the merged training set). 320 only: the app's dribble screen
#    only accepts a 320 file. Run this only if step 5 / 6 look good. The file name is what the app reads:
#    yolo26n_320_ballrim_dribble_v1_int8.tflite -> input size 320, labels ball/rim (name contains "ballrim"), dribble screen only ("_dribble_").
size = 320
target = f'{OUT_DIR}/yolo26n_{size}_{TAG}_int8.tflite'
if os.path.exists(target):
    print('skip (already exported):', target)
else:
    mm = YOLO(f'{RUNS_DIR}/{RUN_NAME}/weights/best.pt')
    try:
        path = mm.export(format='litert', imgsz=size, quantize=8, data=f'{D}/data.yaml')
    except Exception as e:
        print(f'format=litert failed ({e!r}); trying format=tflite')
        path = mm.export(format='tflite', imgsz=size, int8=True, data=f'{D}/data.yaml')
    shutil.copy(path, target); print('saved', target)
rows = []
for setname, yml, split in (('dribble round (held out)', f'{D}/own_val.yaml', 'val'), ('public test', f'{D}/public_test.yaml', 'test')):
    r = YOLO(target, task='detect').val(data=yml, imgsz=size, split=split, batch=1, plots=False, verbose=False)
    for i, cls in r.names.items():
        if setname.startswith('dribble') and cls == 'rim': continue
        rows.append(dict(file=os.path.basename(target), set=setname, cls=cls, mAP50=round(float(r.box.ap50[i]), 3), recall=round(float(r.box.r[i]), 3)))
print(pd.DataFrame(rows).to_string(index=False))
hit, tot = app_recall(target)
print(f'INT8 file: ball found on {hit}/{tot} labelled dribble pictures ({100*hit/max(1,tot):.0f} %) at score >= 0.30')
""")

md(r"""
## Next
Paste the tables from **step 5**, the two lines from **step 6** and the table from **step 8** to Claude Code.

Pass criteria: on the held-out dribble round the **ball recall clearly above v1's** (needs REVIEWED labels), the INT8 file not much worse than the FP32 model, and then,
after copying `yolo26n_320_ballrim_dribble_v1_int8.tflite` into `android/app/src/main/assets/`, a live 60 s round whose count is **within about 10 % of your own count**.
The public-test ball mAP50 (>= 0.80) only matters if this model is ever used for shots: it is not (the shot tracker ignores files with `_dribble_` in the name).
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
