"""Generates ml/notebooks/10_train_shot_v3.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 10 – Fine-tune the shot detector on our own court frames (ball + rim, "v3")

Starts from the **v1 weights** (`yolo26n_320_ballrim_v1`) and trains a little more on the public data **plus** our own frames (side and centre views,
including the native-resolution rim crops of the centre view), so the model keeps what it knows and learns our lighting, blur and camera angles.

Own data, in order of preference (all on Drive in `MyDrive/BenchWarmer/datasets/`):
1. `bw_own_v3_reviewed.zip` - YOUR corrected labels (best; the only one that gives a trustworthy recall number)
2. `bw_own_v3_review_auto.zip` - app labels + auto suggestions from notebook 09 (NOT reviewed)
3. `bw_own_v3_review.zip` - app labels only (NOT reviewed)
If the data is not reviewed, frames without any ball label are left out of training (a visible but unlabelled ball would teach the model to ignore balls)
and the own-session recall number below is **meaningless** (it only measures balls the app already found).

Before you start: Runtime -> Change runtime type -> **T4 GPU**. Then Run all. Re-runnable: resumes from Drive; finished steps are skipped. About 30-60 min.
""")

code(r"""
# 1. GPU, Drive, paths.
!nvidia-smi --query-gpu=name,memory.total --format=csv
from google.colab import drive
drive.mount('/content/drive')
import os, glob, shutil
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
PUBLIC_ZIP = f'{DRIVE_ROOT}/datasets/bw_ballrim_v1.zip'
V1_BEST    = f'{DRIVE_ROOT}/runs/yolo26n_320_ballrim_v1/weights/best.pt'
TAG        = 'ballrim_v3'
RUN_NAME   = f'yolo26n_320_{TAG}'
RUNS_DIR   = f'{DRIVE_ROOT}/runs'
OUT_DIR    = f'{DRIVE_ROOT}/models/{TAG}'
os.makedirs(OUT_DIR, exist_ok=True)
for z in ('bw_own_v3_reviewed.zip', 'bw_own_v3_review_auto.zip', 'bw_own_v3_review.zip'):
    if os.path.exists(f'{DRIVE_ROOT}/datasets/{z}'):
        OWN_ZIP, REVIEWED = f'{DRIVE_ROOT}/datasets/{z}', z == 'bw_own_v3_reviewed.zip'
        break
else:
    raise SystemExit('no own-data zip found on Drive (see the text at the top)')
assert os.path.exists(PUBLIC_ZIP) and os.path.exists(V1_BEST), 'public dataset zip or v1 weights missing on Drive'
print('own data:', OWN_ZIP, '| reviewed:', REVIEWED)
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
print('public classes:', pub['names'])
assert list(pub['names'].values() if isinstance(pub['names'], dict) else pub['names']) == ['ball', 'rim'], 'class order must be ball, rim'
for s in ('train', 'val', 'test'):
    print('public', s, len(os.listdir(f'{PUB}/images/{s}')))
""")

code(r"""
# 3. Build ONE own dataset in YOLO layout. Split by SESSION: pictures from 2026-12-07 are the validation set, earlier days train.
#    (The own zip is flat: review/<name>.jpg + <name>.txt; the file name starts with the session, e.g. 20261207_185721_f000123_clip_full.jpg.)
import pandas as pd
flat = f'{OWN}/review' if os.path.isdir(f'{OWN}/review') else OWN
VAL_PREFIX = '20261207'
REPEAT = 3                                   # own training pictures are repeated this many times (public set is ~7,000 pictures)
D = '/content/merged'
shutil.rmtree(D, ignore_errors=True)
for p in ('images/train', 'labels/train', 'images/val', 'labels/val', 'images/own_val', 'labels/own_val'):
    os.makedirs(f'{D}/{p}', exist_ok=True)
for s in ('train', 'val'):                                           # public data
    for f in os.listdir(f'{PUB}/images/{s}'):
        os.symlink(f'{PUB}/images/{s}/{f}', f'{D}/images/{s}/pub_{f}')
        lab = f'{PUB}/labels/{s}/{os.path.splitext(f)[0]}.txt'
        if os.path.exists(lab): os.symlink(lab, f'{D}/labels/{s}/pub_{os.path.splitext(f)[0]}.txt')
n_tr = n_va = skipped = 0
for jpg in sorted(glob.glob(f'{flat}/*.jpg')):
    stem = os.path.basename(jpg)[:-4]
    lab = open(f'{flat}/{stem}.txt').read() if os.path.exists(f'{flat}/{stem}.txt') else ''
    has_ball = any(l.startswith('0 ') for l in lab.split('\n'))
    if stem.startswith(VAL_PREFIX):
        shutil.copy(jpg, f'{D}/images/own_val/{stem}.jpg'); open(f'{D}/labels/own_val/{stem}.txt', 'w').write(lab); n_va += 1
    else:
        if not REVIEWED and not has_ball:                            # unreviewed + no ball label = maybe an unlabelled ball: leave it out
            skipped += 1; continue
        for r in range(REPEAT):
            shutil.copy(jpg, f'{D}/images/train/own{r}_{stem}.jpg'); open(f'{D}/labels/train/own{r}_{stem}.txt', 'w').write(lab)
        n_tr += 1
print(f'own train pictures: {n_tr} (x{REPEAT}), skipped without ball label: {skipped}, own validation pictures: {n_va}')
open(f'{D}/data.yaml', 'w').write(f'path: {D}\ntrain: images/train\nval: [images/val, images/own_val]\nnames:\n  0: ball\n  1: rim\n')
open(f'{D}/own_val.yaml', 'w').write(f'path: {D}\ntrain: images/own_val\nval: images/own_val\nnames:\n  0: ball\n  1: rim\n')
open(f'{D}/public_test.yaml', 'w').write(f'path: {PUB}\ntrain: images/test\nval: images/test\ntest: images/test\nnames:\n  0: ball\n  1: rim\n')
""")

code(r"""
# 4. Fine-tune from v1. Low learning rate: we want to ADD our conditions, not forget the public data. Resumes after a disconnect.
from ultralytics import YOLO
IMGSZ, EPOCHS, PATIENCE, BATCH = 320, 50, 15, 64
run_dir = f'{RUNS_DIR}/{RUN_NAME}'
last, done = f'{run_dir}/weights/last.pt', f'{run_dir}/DONE'
if os.path.exists(done):
    print('already trained - skipping')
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
# 5. THE RESULT - paste this table to Claude. Ball and rim separately; v1 vs v3 on the SAME two test sets.
#    (a) public test set (637 pictures): ball mAP50 must stay >= 0.80.   (b) own validation session (2026-12-07): ball should improve.
import pandas as pd
rows = []
for name, path in (('v1', V1_BEST), ('v3', f'{RUNS_DIR}/{RUN_NAME}/weights/best.pt')):
    m = YOLO(path)
    for setname, yml in (('public test', f'{D}/public_test.yaml'), ('own val 12-07', f'{D}/own_val.yaml')):
        r = m.val(data=yml, imgsz=IMGSZ, split='test' if setname == 'public test' else 'val', plots=False, verbose=False)
        for i, cls in r.names.items():
            rows.append(dict(model=name, set=setname, cls=cls, mAP50=round(float(r.box.ap50[i]), 3),
                             precision=round(float(r.box.p[i]), 3), recall=round(float(r.box.r[i]), 3)))
table = pd.DataFrame(rows)
print(table.to_string(index=False))
print('\nlabels reviewed by a human:', REVIEWED)
if not REVIEWED:
    print('!! own labels NOT reviewed: the own-session recall above only counts balls the app already found - do not judge v3 on it.')
table.to_csv(f'{run_dir}/own_vs_public_metrics.csv', index=False)
""")

code(r"""
# 6. Look at v3 on a few own validation pictures (red = ball, blue = rim). Are the balls found?
from google.colab.patches import cv2_imshow
import cv2, random, numpy as np
random.seed(2)
m = YOLO(f'{RUNS_DIR}/{RUN_NAME}/weights/best.pt')
files = sorted(glob.glob(f'{D}/images/own_val/*.jpg'))
tiles = []
for f in random.sample(files, min(12, len(files))):
    img = cv2.imread(f)
    for b in m.predict(f, imgsz=IMGSZ, conf=0.35, verbose=False)[0].boxes:
        x1, y1, x2, y2 = [int(v) for v in b.xyxy[0]]
        cv2.rectangle(img, (x1 - 3, y1 - 3), (x2 + 3, y2 + 3), (0, 0, 255) if int(b.cls) == 0 else (255, 120, 0), max(2, img.shape[1] // 300))
    tiles.append(cv2.resize(img, (480, 360)))
while len(tiles) % 4: tiles.append(np.zeros((360, 480, 3), np.uint8))
cv2_imshow(np.vstack([np.hstack(tiles[i:i + 4]) for i in range(0, len(tiles), 4)]))
""")

code(r"""
# 7. INT8 export for the phone (same approach as 03_export; calibration pictures = the merged training set). Run this only if step 5 passed.
MODEL_FILES = {}
for size in (320, 256):
    target = f'{OUT_DIR}/yolo26n_{size}_{TAG}_int8.tflite'
    if os.path.exists(target):
        print('skip (already exported):', target); continue
    mm = YOLO(f'{RUNS_DIR}/{RUN_NAME}/weights/best.pt')
    try:
        path = mm.export(format='litert', imgsz=size, quantize=8, data=f'{D}/data.yaml')
    except Exception as e:
        print(f'format=litert failed ({e!r}); trying format=tflite')
        path = mm.export(format='tflite', imgsz=size, int8=True, data=f'{D}/data.yaml')
    shutil.copy(path, target); print('saved', target)
rows = []
for f in sorted(os.listdir(OUT_DIR)):
    if f.endswith('.tflite'):
        size = int(f.split('_')[1])
        for setname, yml, split in (('public test', f'{D}/public_test.yaml', 'test'), ('own val 12-07', f'{D}/own_val.yaml', 'val')):
            r = YOLO(f'{OUT_DIR}/{f}', task='detect').val(data=yml, imgsz=size, split=split, batch=1, plots=False, verbose=False)
            for i, cls in r.names.items():
                rows.append(dict(file=f, set=setname, cls=cls, mAP50=round(float(r.box.ap50[i]), 3), recall=round(float(r.box.r[i]), 3)))
print(pd.DataFrame(rows).to_string(index=False))
""")

md(r"""
## Next
Paste the table from **step 5** (and step 7 if you ran it). Pass criteria: public-test **ball mAP50 >= 0.80** (v1: 0.832 FP32 / 0.821 INT8), rim >= 0.98,
and own-session **ball recall clearly above v1's** (only meaningful with reviewed labels). Then Claude copies the `.tflite` into the app, benchmarks FPS / heat
and replays the recorded sessions (shot accuracy must not get worse).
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
