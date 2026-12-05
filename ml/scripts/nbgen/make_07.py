"""Generates ml/notebooks/07_roi_test.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 07 – Does a closer look find the ball? (centre camera, crop test)

From half court the ball is only about 10 px wide, and the app shrinks the whole 1280 px picture to 320 px for the detector, so the ball
is ~3 px. This notebook runs the same ball detector (v1, INT8, 320) on **279 clean frames** of 24 real centre-view shots in four ways and counts
how often the ball is found:

1. **app live** - what the phone actually detected at that moment (from the recording file),
2. **whole picture** - the full frame shrunk to 320 (what the app does; re-run here for a fair comparison),
3. **rim crop** - a native-resolution crop around the rim (where the ball goes through),
4. **shooter crop** - a native-resolution crop around the shooter (where the ball is in the hands and released).

Before you start: `roi_test_frames.zip` (one file, 65 MB, from the PC folder `ml/data/`) must be in `MyDrive/BenchWarmer/datasets/`.
(If you uploaded the 8 small parts instead, that works too.)
Runtime: **CPU** is enough (about 2 minutes). Then Runtime → **Run all**.
""")

code(r"""
# 1. Mount Drive, find the files.
from google.colab import drive
drive.mount('/content/drive')
import os
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
DATASETS = f'{DRIVE_ROOT}/datasets'
MODEL = f'{DRIVE_ROOT}/models/ballrim_v1/yolo26n_320_ballrim_v1_int8.tflite'
OUT   = f'{DRIVE_ROOT}/datasets/roi_test_out'
os.makedirs(OUT, exist_ok=True)
import glob
ZIP = f'{DATASETS}/roi_test_frames.zip'
print('one zip:', os.path.exists(ZIP), '| or small parts:', len(glob.glob(f'{DATASETS}/roi_test_part*.zip')), 'of 8 | model:', os.path.exists(MODEL))
""")

code(r"""
# 2. Install Ultralytics, unzip the frames.
%pip install -q -U ultralytics
import zipfile, shutil
DATA = '/content/roi'
if not os.path.exists(f'{DATA}/frames.csv'):
    os.makedirs(DATA, exist_ok=True)
    if os.path.exists(ZIP):
        zipfile.ZipFile(ZIP).extractall(DATA)
    else:
        for z in sorted(glob.glob(f'{DATASETS}/roi_test_part*.zip')):
            zipfile.ZipFile(z).extractall(DATA)
        shutil.copy(f'{DATASETS}/roi_test_frames.csv', f'{DATA}/frames.csv')
print(len(os.listdir(f'{DATA}/frames')), 'frames (should be 279)')
""")

code(r"""
# 3. The detector and the four ways of looking.
import cv2, numpy as np, pandas as pd
from ultralytics import YOLO
model = YOLO(MODEL, task='detect')
CONF = 0.35                       # the app's own threshold (VisionPipeline.SCORE_THRESHOLD)
df = pd.read_csv(f'{DATA}/frames.csv', dtype=str).fillna('')

def nums(s):
    return [float(x) for x in s.split()] if s else None

def best_ball(img):
    # the most confident 'ball' (class 0) in this picture: (score, x1, y1, x2, y2) or None. The picture is letterboxed to 320 by Ultralytics.
    r = model.predict(img, imgsz=320, conf=0.1, verbose=False)[0]
    best = None
    for b in r.boxes:
        if int(b.cls) == 0:
            sc = float(b.conf)
            if best is None or sc > best[0]:
                best = (sc, *b.xyxy[0].tolist())
    return best

def crop_at(img, cx, cy, w, h):
    H, W = img.shape[:2]
    w, h = min(w, W), min(h, H)
    x0 = int(max(0, min(W - w, cx - w / 2)))
    y0 = int(max(0, min(H - h, cy - h / 2)))
    return img[y0:y0 + int(h), x0:x0 + int(w)], x0, y0

def detect_in_crop(img, cx, cy, w, h):
    c, x0, y0 = crop_at(img, cx, cy, w, h)
    d = best_ball(c)
    return None if d is None else (d[0], d[1] + x0, d[2] + y0, d[3] + x0, d[4] + y0)

def rim_crop(img, rim):
    rw = rim[2] - rim[0]
    w = max(320, 8 * rw); h = 0.75 * w
    return detect_in_crop(img, (rim[0] + rim[2]) / 2, (rim[1] + rim[3]) / 2 + 0.35 * h, w, h)    # a bit below the rim: the ball falls through the net

def shooter_crop(img, p):
    pw, ph = p[2] - p[0], p[3] - p[1]
    side = max(320, 1.7 * max(pw, ph))
    return detect_in_crop(img, (p[0] + p[2]) / 2, p[1] + 0.4 * ph, side, side)                  # centred high: the ball is at chest height or above the head

rows = []
for _, r in df.iterrows():
    img = cv2.imread(f'{DATA}/frames/{r.file}')
    rim, person = nums(r.rim), nums(r.person)
    whole = best_ball(img)
    rimd = rim_crop(img, rim) if rim else None
    shoot = shooter_crop(img, person) if person else None
    app = (float(r.app_ball_score), *nums(r.app_ball)) if r.app_ball_score else None
    rows.append(dict(file=r.file, shot=int(r.shot_no), phase=r.phase, truth=r.truth, app=app, whole=whole, rim=rimd, shooter=shoot))
res = pd.DataFrame(rows)
print('done', len(res), 'frames')
""")

code(r"""
# 4. THE RESULT - paste this table to Claude.
def found(x, thr=CONF):
    return x is not None and x[0] >= thr

modes = ['app', 'whole', 'rim', 'shooter']
res['any_crop'] = [found(a) or found(b) for a, b in zip(res['rim'], res['shooter'])]
res['any_mode'] = [found(r['whole']) or found(r['rim']) or found(r['shooter']) for _, r in res.iterrows()]
table = []
for phase in ['before_release', 'flight', 'after', 'ALL']:
    sub = res if phase == 'ALL' else res[res.phase == phase]
    row = {'phase': phase, 'frames': len(sub)}
    for m in modes:
        row[m] = round(100 * np.mean([found(x) for x in sub[m]]), 0)
    row['rim OR shooter'] = round(100 * sub['any_crop'].mean(), 0)
    row['any of whole/rim/shooter'] = round(100 * sub['any_mode'].mean(), 0)
    table.append(row)
print(f'Percent of frames in which the ball was found (score >= {CONF:.2f})')
print(pd.DataFrame(table).to_string(index=False))

print()
print('Only the shots the app got wrong (it said MISS, truth MAKE), flight frames:')
sub = res[(res.phase == 'flight') & (res.truth == 'MAKE')]
print({m: round(100 * np.mean([found(x) for x in sub[m]]), 0) for m in modes}, 'frames:', len(sub))
""")

code(r"""
# 5. Look at it: coloured boxes on 3 random shots. red = whole picture, green = rim crop, blue = shooter crop, yellow = what the app saw live.
# Check that the boxes really sit on the ball (a crop can also find false balls: wheels, hands, white marks).
from google.colab.patches import cv2_imshow
import random
random.seed(7)
shots = sorted(res.shot.unique())
for s in random.sample(shots, 3):
    sub = res[res.shot == s]
    tiles = []
    for _, r in sub.iterrows():
        img = cv2.imread(f'{DATA}/frames/{r.file}')
        for name, col in (('whole', (0, 0, 255)), ('rim', (0, 200, 0)), ('shooter', (255, 120, 0)), ('app', (0, 220, 255))):
            d = r[name]
            if found(d):
                x1, y1, x2, y2 = [int(v) for v in d[1:5]]
                cv2.rectangle(img, (x1 - 6, y1 - 6), (x2 + 6, y2 + 6), col, 4)
        tiles.append(cv2.resize(img, (480, 360)))
    while len(tiles) % 4:
        tiles.append(np.zeros((360, 480, 3), np.uint8))
    sheet = np.vstack([np.hstack(tiles[i:i + 4]) for i in range(0, len(tiles), 4)])
    cv2.imwrite(f'{OUT}/shot_{s:03d}.jpg', sheet)
    print('shot', s, '| truth', sub.truth.iloc[0], '| app said', df[df.shot_no == str(s)].app_said.iloc[0])
    cv2_imshow(cv2.resize(sheet, (sheet.shape[1] // 2, sheet.shape[0] // 2)))
""")

md(r"""
## Next
Paste the output of **step 4** (the table) to Claude Code. If the crops find the ball much more often, Claude builds the extra look into the app
(only while a shot is in flight, to keep the phone cool). Also tell Claude if the coloured boxes in **step 5** really sit on the ball.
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
