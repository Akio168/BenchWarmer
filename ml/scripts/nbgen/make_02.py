"""Generates ml/notebooks/02_train.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 02 – Train the ball/rim detector (Phase 2)

Trains YOLO nano at **320×320** on the dataset zip made by `01_dataset`
(v2: `bw_ballrimperson_v2.zip` – ball, rim, person; v1 was `bw_ballrim_v1.zip`).

**Before running:** Runtime → Change runtime type → **T4 GPU**. Then Runtime → **Run all**.

**Colab disconnected?** Just reconnect and Run all again: every epoch is saved to Drive and
training **resumes where it stopped**. Finished models are skipped.

Time: roughly 1–1.5 h per model on a free T4 (100 epochs). Free Colab sessions are limited,
so `yolo26n` trains first; `yolo11n` (for comparison) trains after it if time allows.
""")

code(r"""
# 1. Check the GPU and mount Drive.
!nvidia-smi --query-gpu=name,memory.total --format=csv
from google.colab import drive
drive.mount('/content/drive')

import os
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
TAG        = 'ballrimperson_v2'                      # v1 was 'ballrim_v1'
DATA_ZIP   = f'{DRIVE_ROOT}/datasets/bw_{TAG}.zip'
RUNS_DIR   = f'{DRIVE_ROOT}/runs'                  # checkpoints live here (survive disconnects)
DATA_DIR   = f'/content/bw_{TAG}'                     # dataset unzipped to fast local disk
os.makedirs(RUNS_DIR, exist_ok=True)
assert os.path.exists(DATA_ZIP), 'Run 01_dataset first – dataset zip not found on Drive'
""")

code(r"""
# 2. Install Ultralytics.
%pip install -q -U ultralytics
import ultralytics
ultralytics.checks()
""")

code(r"""
# 3. Unzip the dataset to local disk (much faster to read than Drive) and point data.yaml at it.
import shutil, yaml
if not os.path.exists(f'{DATA_DIR}/data.yaml'):
    shutil.unpack_archive(DATA_ZIP, DATA_DIR)
cfg = yaml.safe_load(open(f'{DATA_DIR}/data.yaml'))
cfg['path'] = DATA_DIR
yaml.safe_dump(cfg, open(f'{DATA_DIR}/data.yaml', 'w'), sort_keys=False)
for split in ('train', 'val', 'test'):
    n = len(os.listdir(f'{DATA_DIR}/images/{split}')) if os.path.isdir(f'{DATA_DIR}/images/{split}') else 0
    print(f'{split:5}: {n} images')
print('classes:', cfg['names'])
""")

md(r"""
## Training settings
Kept close to Ultralytics defaults (they work well); the main choices are the small input size
(320, decided in Phase 1) and enough epochs with early stopping.
""")

code(r"""
# 4. Settings.
MODELS   = ['yolo26n']              # chosen in v1 (better on the ball); add 'yolo11n' to compare
IMGSZ    = 320
EPOCHS   = 100
PATIENCE = 25        # stop early if validation mAP hasn't improved for 25 epochs
BATCH    = 64        # fits a T4 easily at 320 px
""")

code(r"""
# 5. Train each model, resuming from Drive if a previous session was cut off.
from ultralytics import YOLO

def run_name(m):
    return f'{m}_{IMGSZ}_{TAG}'

for m in MODELS:
    run_dir = f'{RUNS_DIR}/{run_name(m)}'
    last, done = f'{run_dir}/weights/last.pt', f'{run_dir}/DONE'
    if os.path.exists(done):
        print(f'✓ {m}: already trained – skipping')
        continue
    if os.path.exists(last):
        print(f'↻ {m}: resuming from {last}')
        try:
            YOLO(last).train(resume=True)
        except AssertionError as e:
            # Happens if the session died right after the last epoch, before DONE was written.
            if 'nothing to resume' not in str(e).lower():
                raise
            print(f'{m}: training had already finished')
    else:
        print(f'▶ {m}: starting training')
        YOLO(f'{m}.pt').train(          # start from COCO-pretrained weights ("transfer learning")
            data=f'{DATA_DIR}/data.yaml', imgsz=IMGSZ, epochs=EPOCHS, patience=PATIENCE,
            batch=BATCH, project=RUNS_DIR, name=run_name(m), exist_ok=True,
            cache='ram',                # keep images in memory → faster epochs
            plots=True)
    open(done, 'w').write('finished\n')
    print(f'✓ {m}: done → {run_dir}/weights/best.pt')
""")

code(r"""
# 6. Accuracy per class on the validation AND test sets (ball is the class that matters most).
#    mAP50 = how well boxes are found (overlap ≥ 50%); mAP50-95 = also how tight the boxes are.
import pandas as pd
rows = []
for m in MODELS:
    best = f'{RUNS_DIR}/{run_name(m)}/weights/best.pt'
    if not os.path.exists(best):
        continue
    model = YOLO(best)
    for split in ('val', 'test'):
        r = model.val(data=f'{DATA_DIR}/data.yaml', imgsz=IMGSZ, split=split, plots=False, verbose=False)
        for i, cls in r.names.items():
            rows.append(dict(model=m, split=split, cls=cls,
                             mAP50=round(float(r.box.ap50[i]), 3), mAP50_95=round(float(r.box.ap[i]), 3),
                             precision=round(float(r.box.p[i]), 3), recall=round(float(r.box.r[i]), 3)))
table = pd.DataFrame(rows)
print(table.to_string(index=False))
table.to_csv(f'{RUNS_DIR}/{TAG}_metrics.csv', index=False)
""")

code(r"""
# 7. Training curves and example predictions for the first model.
from IPython.display import Image, display
run_dir = f'{RUNS_DIR}/{run_name(MODELS[0])}'
for f in ('results.png', 'val_batch0_pred.jpg'):
    if os.path.exists(f'{run_dir}/{f}'):
        print(f); display(Image(f'{run_dir}/{f}', width=1000))
""")

md(r"""
## Next
Paste the **table from step 6** to Claude Code. Then run `03_export` to make the phone model.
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
