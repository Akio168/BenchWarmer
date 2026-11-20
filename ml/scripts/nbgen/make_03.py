"""Generates ml/notebooks/03_export.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 03 – Export the trained ball/rim model for the phone (Phase 2)

Converts `best.pt` from `02_train` into **INT8 `.tflite`** files the app can run (LiteRT),
at 320×320 (main) and 256×256 (speed experiment), and saves them to Drive.

Runtime: **CPU** is enough. Then Runtime → **Run all**. Re-runnable: finished exports are skipped.
""")

code(r"""
# 1. Mount Drive and locate the trained models.
from google.colab import drive
drive.mount('/content/drive')
import os
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
RUNS_DIR   = f'{DRIVE_ROOT}/runs'
TAG        = 'ballrimperson_v2'                      # v1 was 'ballrim_v1'
DATA_ZIP   = f'{DRIVE_ROOT}/datasets/bw_{TAG}.zip'
OUT_DIR    = f'{DRIVE_ROOT}/models/{TAG}'
DATA_DIR   = f'/content/bw_{TAG}'
os.makedirs(OUT_DIR, exist_ok=True)

MODELS = ['yolo26n']          # add 'yolo11n' to export it too
SIZES  = [320, 256]           # 320 = main; 256 = faster, but small balls get harder to see
for m in MODELS:
    print(m, os.path.exists(f'{RUNS_DIR}/{m}_320_{TAG}/weights/best.pt'))
""")

code(r"""
# 2. Install Ultralytics and unzip the dataset (INT8 needs real images to calibrate the number ranges).
%pip install -q -U ultralytics
import shutil, yaml
if not os.path.exists(f'{DATA_DIR}/data.yaml'):
    shutil.unpack_archive(DATA_ZIP, DATA_DIR)
cfg = yaml.safe_load(open(f'{DATA_DIR}/data.yaml'))
cfg['path'] = DATA_DIR
yaml.safe_dump(cfg, open(f'{DATA_DIR}/data.yaml', 'w'), sort_keys=False)
print('classes:', cfg['names'])
""")

code(r"""
# 3. Export. File names carry model, input size, dataset and quantization, e.g.
#    yolo26n_320_ballrimperson_v2_int8.tflite (the app reads input size AND class names from the name).
from ultralytics import YOLO

def export(m, size):
    target = f'{OUT_DIR}/{m}_{size}_{TAG}_int8.tflite'
    if os.path.exists(target):
        print('skip (already exported):', target); return target
    model = YOLO(f'{RUNS_DIR}/{m}_320_{TAG}/weights/best.pt')
    try:
        path = model.export(format='litert', imgsz=size, quantize=8, data=f'{DATA_DIR}/data.yaml')
    except Exception as e:
        print(f'format=litert failed ({e!r}); trying format=tflite')
        path = model.export(format='tflite', imgsz=size, int8=True, data=f'{DATA_DIR}/data.yaml')
    shutil.copy(path, target)
    print('saved', target)
    return target

exported = []
for m in MODELS:
    for size in SIZES:
        try:
            exported.append(export(m, size))
        except Exception as e:
            print(f'!! {m} {size} failed: {e!r}')
""")

code(r"""
# 4. Check the files: input should be float32 [1, 3, S, S]; output [1, 4 + classes, N]
#    = [1, 7, N] for v2 (ball, rim, person), with N = 2100 at 320 or 1344 at 256.
try:
    from ai_edge_litert.interpreter import Interpreter
except ImportError:
    import tensorflow as tf
    Interpreter = tf.lite.Interpreter
for f in sorted(os.listdir(OUT_DIR)):
    if f.endswith('.tflite'):
        it = Interpreter(model_path=f'{OUT_DIR}/{f}')
        print(f'{f}  ({os.path.getsize(f"{OUT_DIR}/{f}")/1e6:.1f} MB)')
        for d in it.get_input_details():  print('   in ', d['shape'], d['dtype'].__name__)
        for d in it.get_output_details(): print('   out', d['shape'], d['dtype'].__name__)
""")

code(r"""
# 5. Accuracy after INT8 conversion (quantization can cost a little accuracy – check the ball).
import pandas as pd
rows = []
for f in sorted(os.listdir(OUT_DIR)):
    if not f.endswith('.tflite'):
        continue
    size = int(f.split('_')[1])
    r = YOLO(f'{OUT_DIR}/{f}', task='detect').val(data=f'{DATA_DIR}/data.yaml', imgsz=size,
                                                  split='test', batch=1, plots=False, verbose=False)
    for i, cls in r.names.items():
        rows.append(dict(file=f, cls=cls, mAP50=round(float(r.box.ap50[i]), 3),
                         precision=round(float(r.box.p[i]), 3), recall=round(float(r.box.r[i]), 3)))
print(pd.DataFrame(rows).to_string(index=False))
""")

md(r"""
## Next
Paste the outputs of **step 4** and **step 5** to Claude Code. Claude then copies the `.tflite`
files into the app and benchmarks them on the phone.
""")

nb = {"cells": cells,
      "metadata": {"colab": {"provenance": []},
                   "kernelspec": {"display_name": "Python 3", "name": "python3"},
                   "language_info": {"name": "python"}},
      "nbformat": 4, "nbformat_minor": 0}
for c in nb["cells"]:
    lines = c["source"].split("\n")
    c["source"] = [l + "\n" for l in lines[:-1]] + [lines[-1]]
json.dump(nb, open(sys.argv[1], "w", encoding="utf-8"), indent=1, ensure_ascii=False)
print("wrote", sys.argv[1], len(cells), "cells")
