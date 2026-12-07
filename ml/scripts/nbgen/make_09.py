"""Generates ml/notebooks/09_autolabel.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 09 – Find the balls the app missed (auto-label suggestions) – optional, for shot detector v3

The pre-labels made on the PC (`bw_own_v3_review.zip`) only contain what the app's own detector already found (score >= 0.5). Blurred, tiny or hidden
balls are missing, and training on frames where a visible ball has no label would teach the model to ignore balls. This notebook runs a **text-prompted
detector (YOLO-World, prompt "basketball")** on every picture and adds the extra ball boxes it finds as SUGGESTIONS. **You must still look at them**
(step 5 shows pictures; step 6 writes the merged zip that you upload to Roboflow / CVAT and correct).

Before you start: `bw_own_v3_review.zip` (426 MB, from the PC folder `ml/data/`) must be in `MyDrive/BenchWarmer/datasets/`.
Runtime: **T4 GPU** (about 5-10 minutes for 3,000 pictures). Then Runtime -> **Run all**. Re-runnable.
""")

code(r"""
# 1. Mount Drive, unzip the review set.
!nvidia-smi --query-gpu=name,memory.total --format=csv
from google.colab import drive
drive.mount('/content/drive')
import os, shutil, glob
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
ZIP  = f'{DRIVE_ROOT}/datasets/bw_own_v3_review.zip'
OUT  = f'{DRIVE_ROOT}/datasets/bw_own_v3_auto'
DATA = '/content/review'
os.makedirs(OUT, exist_ok=True)
assert os.path.exists(ZIP), 'upload bw_own_v3_review.zip to MyDrive/BenchWarmer/datasets/ first'
if not os.path.isdir(f'{DATA}/review'):
    shutil.unpack_archive(ZIP, DATA)
imgs = sorted(glob.glob(f'{DATA}/review/*.jpg'))
print(len(imgs), 'pictures')
""")

code(r"""
# 2. Install Ultralytics and load YOLO-World (downloads the small weights on first use).
%pip install -q -U ultralytics
from ultralytics import YOLOWorld
world = YOLOWorld('yolov8s-worldv2.pt')
world.set_classes(['basketball'])        # the text prompt
CONF = 0.05                              # low on purpose: we keep the score and decide later
""")

code(r"""
# 3. Run it on every picture. Big pictures (the 1280-px centre frames) are run at 1280 so the ~10-px ball keeps some pixels.
import cv2, pandas as pd, numpy as np
rows = []
for k, f in enumerate(imgs):
    h, w = cv2.imread(f).shape[:2]
    r = world.predict(f, imgsz=1280 if w >= 1000 else 640, conf=CONF, verbose=False)[0]
    for b in r.boxes:
        x1, y1, x2, y2 = [float(v) for v in b.xyxy[0]]
        rows.append(dict(file=os.path.basename(f), w=w, h=h, x1=x1, y1=y1, x2=x2, y2=y2, score=float(b.conf)))
    if k % 500 == 0: print(k, 'of', len(imgs))
cand = pd.DataFrame(rows)
print(len(cand), 'candidate boxes')
""")

code(r"""
# 4. Clean the candidates: sensible ball size, not the same as a label we already have, not a FIXED false ball (same spot in many pictures of one session).
def read_labels(stem, w, h):
    out = []
    p = f'{DATA}/review/{stem}.txt'
    for l in open(p).read().split('\n'):
        if l.strip():
            c, x, y, bw, bh = l.split(); c = int(c); x, y, bw, bh = float(x) * w, float(y) * h, float(bw) * w, float(bh) * h
            out.append((c, x - bw / 2, y - bh / 2, x + bw / 2, y + bh / 2))
    return out

def iou(a, b):
    ix = max(0, min(a[2], b[2]) - max(a[0], b[0])); iy = max(0, min(a[3], b[3]) - max(a[1], b[1]))
    inter = ix * iy; u = (a[2]-a[0])*(a[3]-a[1]) + (b[2]-b[0])*(b[3]-b[1]) - inter
    return inter / u if u > 0 else 0

keep = []
for _, r in cand.iterrows():
    bw, bh = r.x2 - r.x1, r.y2 - r.y1
    if not (4 <= bw <= 0.2 * r.w and 4 <= bh <= 0.2 * r.h and 0.5 <= bw / bh <= 2.0): continue       # ball-like size and shape
    labs = read_labels(r.file[:-4], r.w, r.h)
    if any(iou((r.x1, r.y1, r.x2, r.y2), l[1:]) > 0.3 for l in labs if l[0] == 0): continue         # already labelled
    if any(iou((r.x1, r.y1, r.x2, r.y2), l[1:]) > 0.3 for l in labs if l[0] == 1): continue         # that is the rim, not a ball
    keep.append(r)
cand = pd.DataFrame(keep)
cand['session'] = cand.file.str[:15]                       # e.g. 20261207_185721
cand['cell'] = list(zip((cand.x1 // 16).astype(int), (cand.y1 // 16).astype(int), cand.session))
static = cand.groupby('cell').file.nunique()
cand['static'] = cand.cell.map(static) >= 8                # same 16-px cell in >= 8 pictures: not a moving ball
cand = cand[~cand.static].drop(columns=['cell'])
cand.to_csv(f'{OUT}/autolabel_candidates.csv', index=False)
print(len(cand), 'candidates left;', (cand.score >= 0.35).sum(), 'with score >= 0.35')
""")

code(r"""
# 5. THE RESULT - paste this table to Claude, and LOOK at the pictures below: yellow = rim, green = label from the app, red = NEW suggestion (score printed).
man = pd.read_csv(f'{DATA}/review/manifest.csv')
man['extra'] = man.file.map(cand[cand.score >= 0.35].groupby('file').size()).fillna(0).astype(int)
man['had_ball'] = man.n_ball > 0
print(man.groupby(['split', 'view', 'kind']).agg(images=('file', 'count'), app_ball=('had_ball', 'sum'), new_candidates=('extra', lambda s: int((s > 0).sum()))).to_string())

from google.colab.patches import cv2_imshow
import random
random.seed(1)
show = random.sample(sorted(cand[cand.score >= 0.35].file.unique()), min(12, cand[cand.score >= 0.35].file.nunique()))
tiles = []
for f in show:
    img = cv2.imread(f'{DATA}/review/{f}'); h, w = img.shape[:2]
    for c, x1, y1, x2, y2 in read_labels(f[:-4], w, h):
        cv2.rectangle(img, (int(x1), int(y1)), (int(x2), int(y2)), (0, 255, 0) if c == 0 else (0, 255, 255), max(2, w // 300))
    for _, r in cand[(cand.file == f) & (cand.score >= 0.35)].iterrows():
        cv2.rectangle(img, (int(r.x1) - 4, int(r.y1) - 4), (int(r.x2) + 4, int(r.y2) + 4), (0, 0, 255), max(2, w // 300))
    tiles.append(cv2.resize(img, (480, 360)))
while len(tiles) % 4: tiles.append(np.zeros((360, 480, 3), np.uint8))
sheet = np.vstack([np.hstack(tiles[i:i + 4]) for i in range(0, len(tiles), 4)])
cv2.imwrite(f'{OUT}/autolabel_sample.jpg', sheet); cv2_imshow(sheet)
""")

code(r"""
# 6. Write the merged review zip: the app's labels + the new suggestions with score >= THRESH as extra ball boxes (YOLO txt).
#    Upload bw_own_v3_review_auto.zip to Roboflow / CVAT, delete wrong boxes, add missing ones, export in YOLO format as bw_own_v3_reviewed.zip.
THRESH = 0.35
import zipfile
merged = f'{OUT}/bw_own_v3_review_auto.zip'
extra = cand[cand.score >= THRESH].groupby('file')
with zipfile.ZipFile(merged, 'w', zipfile.ZIP_STORED) as z:
    for f in imgs:
        name = os.path.basename(f)
        z.write(f, 'review/' + name)
        lab = open(f'{DATA}/review/{name[:-4]}.txt').read().rstrip('\n')
        lines = [l for l in lab.split('\n') if l.strip()]
        if name in extra.groups:
            for _, r in extra.get_group(name).iterrows():
                lines.append(f'0 {(r.x1 + r.x2) / 2 / r.w:.6f} {(r.y1 + r.y2) / 2 / r.h:.6f} {(r.x2 - r.x1) / r.w:.6f} {(r.y2 - r.y1) / r.h:.6f}')
        z.writestr('review/' + name[:-4] + '.txt', '\n'.join(lines) + ('\n' if lines else ''))
    z.writestr('review/classes.txt', 'ball\nrim\n')
    z.write(f'{DATA}/review/manifest.csv', 'review/manifest.csv')
print(merged, round(os.path.getsize(merged) / 1e6), 'MB')
""")

md(r"""
## Next
Paste the table from **step 5** and say whether the red boxes in the sample sit on real balls (and roughly how many are wrong).
Then download `bw_own_v3_review_auto.zip` from Drive, review it (see `docs/shot_detector_v3.md`), and put the corrected export back on Drive as
`bw_own_v3_reviewed.zip`. Notebook `10_train_shot_v3` uses it.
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
