"""Generates ml/notebooks/06_export_pose.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 06 – Export a 17-point pose model for the phone (shooter-following)

Exports Ultralytics' **pretrained `yolo26n-pose`** (person box + 17 COCO body points: nose, eyes, ears, shoulders,
elbows, wrists, hips, knees, ankles) as **INT8 `.tflite`** (LiteRT) at 256 and 192 px, plus a FP32 copy at 256 to compare
accuracy. No training: the model is used as is, on a crop around the shooter.

Runtime: **CPU** is enough. Then Runtime → **Run all**. Re-runnable: finished exports are skipped.
Output: `MyDrive/BenchWarmer/models/pose/`.
""")

code(r"""
# 1. Mount Drive, install Ultralytics.
from google.colab import drive
drive.mount('/content/drive')
import os, shutil
OUT_DIR = '/content/drive/MyDrive/BenchWarmer/models/pose'
os.makedirs(OUT_DIR, exist_ok=True)
%pip install -q -U ultralytics
""")

code(r"""
# 2. Export. Names: yolo26n_<size>_pose_int8.tflite (the app reads the input size from the name).
#    INT8 needs sample pictures to calibrate the number ranges: coco8-pose (8 pictures, downloaded automatically).
#    That is a small calibration set, so the FP32 copy is exported too - if INT8 looks much worse, tell Claude.
from ultralytics import YOLO

def export(size, quant):
    target = f'{OUT_DIR}/yolo26n_{size}_pose_{quant}.tflite'
    if os.path.exists(target):
        print('skip (already exported):', target); return target
    model = YOLO('yolo26n-pose.pt')
    if quant == 'int8':
        try:
            path = model.export(format='litert', imgsz=size, quantize=8, data='coco8-pose.yaml')
        except Exception as e:
            print(f'format=litert failed ({e!r}); trying format=tflite')
            path = model.export(format='tflite', imgsz=size, int8=True, data='coco8-pose.yaml')
    else:
        try:
            path = model.export(format='litert', imgsz=size)
        except Exception as e:
            print(f'format=litert failed ({e!r}); trying format=tflite')
            path = model.export(format='tflite', imgsz=size)
    shutil.copy(path, target)
    print('saved', target)
    return target

for size, quant in [(256, 'int8'), (192, 'int8'), (256, 'fp32')]:
    try:
        export(size, quant)
    except Exception as e:
        print(f'!! {size} {quant} failed: {e!r}')
""")

code(r"""
# 3. Check the files: input should be float32 [1, 3, S, S] (or [1, S, S, 3]); output something like [1, 56, N]
#    (4 box + 1 score + 17 x 3 points) or [1, 300, 57] (already filtered).  PASTE THIS OUTPUT TO CLAUDE.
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
# 4. Sanity check on a sample picture (a street scene with people): does each file find people and 17 points?
#    PASTE THIS OUTPUT TOO. (Not a proper accuracy test - that comes from the phone, on the real court.)
import urllib.request
urllib.request.urlretrieve('https://ultralytics.com/images/bus.jpg', '/content/bus.jpg')
for f in sorted(os.listdir(OUT_DIR)):
    if not f.endswith('.tflite'):
        continue
    size = int(f.split('_')[1])
    r = YOLO(f'{OUT_DIR}/{f}', task='pose')('/content/bus.jpg', imgsz=size, verbose=False)[0]
    n = 0 if r.boxes is None else len(r.boxes)
    conf = [] if r.boxes is None else [round(float(c), 2) for c in r.boxes.conf]
    print(f, '-> people found:', n, 'confidences:', conf, ' keypoints per person:',
          None if r.keypoints is None else tuple(r.keypoints.xy.shape[1:]))
""")

md(r"""
## Next
Paste the outputs of **step 3** and **step 4** to Claude Code. Claude then writes the app code for the exact output
shape, copies the `.tflite` into the app and benchmarks it on the phone.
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
