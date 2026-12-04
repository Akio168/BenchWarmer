"""Generates ml/notebooks/01_dataset.ipynb (cells written as plain Python strings)."""
import json, sys

cells = []

def md(text):
    cells.append({"cell_type": "markdown", "metadata": {}, "source": text.strip("\n")})

def code(text):
    cells.append({"cell_type": "code", "execution_count": None, "metadata": {},
                  "outputs": [], "source": text.strip("\n")})

md(r"""
# 01 – Build the detector dataset (Phase 2)

Downloads public basketball datasets from **Roboflow Universe**, converts their classes to ours,
merges them, and saves one zip to Google Drive for `02_train`.

- **v2 (current):** `ball`, `rim`, **`person`** – person lets the app later zoom in on the player
  for pose (shot map). Zip: `bw_ballrimperson_v2.zip`.
- v1 (2026-11-12): `ball`, `rim` only. To rebuild it, set `DATASET_NAME = 'bw_ballrim_v1'` and
  `TARGET_CLASSES = ['ball', 'rim']` in steps 1 and 3.

**Before running:**
1. Runtime → Change runtime type → **CPU** is enough.
2. Add your Roboflow key as a Colab **Secret** (key icon 🔑 in the left sidebar):
   name `ROBOFLOW_API_KEY`, value = your Private API Key, and switch on "Notebook access".
   (If you skip this, the notebook asks for the key in a hidden input box.)
3. Runtime → **Run all**.

Re-runnable: downloads stay on the Colab machine (local disk) for the session, the final zip goes to Drive. Licences: every source is credited in
`ATTRIBUTION.txt` inside the dataset (CC BY 4.0 requires attribution).
""")

code(r"""
# 1. Mount Google Drive (where downloads and the final dataset are kept).
from google.colab import drive
drive.mount('/content/drive')

import os
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
# The raw downloads go to Colab's LOCAL disk, not Drive: Drive is very slow for thousands of small
# files (the merge step took > 30 min reading them from there). Roboflow's download is quick, and only
# the final merged zip (one big file, fast) is written to Drive.
RAW_DIR    = '/content/raw'                        # one folder per downloaded source
DATASET_NAME = 'bw_ballrimperson_v2'               # v1 was 'bw_ballrim_v1' (ball + rim only)
OUT_ZIP    = f'{DRIVE_ROOT}/datasets/{DATASET_NAME}.zip'
WORK       = f'/content/{DATASET_NAME}'            # merged dataset is built here (fast local disk)
os.makedirs(RAW_DIR, exist_ok=True)
print('Drive ready:', DRIVE_ROOT)
""")

code(r"""
# 2. Install the Roboflow client and read the API key (never printed, never saved in the notebook).
%pip install -q roboflow pyyaml
from getpass import getpass
try:
    from google.colab import userdata
    API_KEY = userdata.get('ROBOFLOW_API_KEY')
except Exception:
    API_KEY = None
if not API_KEY:
    API_KEY = getpass('Roboflow Private API Key (hidden): ')
print('API key loaded:', 'yes' if API_KEY else 'NO')
""")

md(r"""
## Sources and class mapping

Each source lists how its class names map to ours. `None` = drop that class.
Names not listed fall back to a simple rule (anything with "ball"/"basketball" → `ball`,
"rim"/"hoop"/"basket" → `rim`, everything else dropped) and are **printed** so you can check them.
`version=None` means "newest version".
""")

code(r"""
# 3. Sources. To add a dataset later, add one entry here and re-run.
# Index order matters - the app relies on it: 0 = ball, 1 = rim, 2 = person.
TARGET_CLASSES = ['ball', 'rim', 'person']

SOURCES = [
    # Not used: the-university-of-arizona-th1yv/basketball-shooting-robot – its only version (v1)
    # labels just 'rim'; balls are visible but unlabeled, which would teach "ball = background".
    dict(workspace='computer-vision-d5fjh', project='basketball-detection-dn6fg', version=4,
         class_map={'ball': 'ball', 'basket': 'rim', 'person': 'person'},
         credit='Basketball detection, computer-vision-d5fjh (Roboflow Universe)'),
    dict(workspace='personal-project-effcw', project='basketball-hoop-ball-and-player-5axdt', version=1,
         class_map={'ball': 'ball', 'hoop': 'rim', '3pt_area': None, 'court': None,
                    'number': None, 'paint': None, 'player': 'person'},
         credit='Basketball Hoop, Ball and Player, personal-project-effcw (Roboflow Universe)'),
]

# Safety check: a source must label BOTH ball and rim. If it labels only one, the other object is
# still visible in its images but unlabeled, which teaches the model "that's background" - harmful.
REQUIRE_ALL_CLASSES = True

# The safety check also covers person: a source without person labels has unlabeled people in
# its images, which would teach "person = background". Both current sources label people.

# Keep at most this fraction of images that end up with no box at all ("background" images).
# A few teach the model what "nothing here" looks like; too many waste training time.
MAX_BACKGROUND_FRACTION = 0.10

def fallback_map(name):
    n = name.lower().strip()
    if 'baseball' in n or 'football' in n or 'volleyball' in n:
        return None
    if 'ball' in n:                       # 'ball', 'basketball', 'sports ball', ...
        return 'ball'
    if any(k in n for k in ('rim', 'hoop', 'basket', 'net')):
        return 'rim'
    if any(k in n for k in ('person', 'player', 'people', 'shooter')):
        return 'person' if 'person' in TARGET_CLASSES else None
    return None
""")

code(r"""
# 4. Download every source to local disk (skipped if already downloaded in this Colab session).
import glob
from roboflow import Roboflow
rf = Roboflow(api_key=API_KEY)

def latest_version_number(project):
    nums = []
    for v in project.versions():
        raw = getattr(v, 'version', None) or str(getattr(v, 'id', '')).split('/')[-1]
        try:
            nums.append(int(raw))
        except (TypeError, ValueError):
            pass
    if not nums:
        raise RuntimeError('no versions found')
    return max(nums)

downloaded = []   # (source dict, local folder)
for src in SOURCES:
    name = f"{src['workspace']}/{src['project']}"
    try:
        project = rf.workspace(src['workspace']).project(src['project'])
        ver = src['version'] or latest_version_number(project)
        folder = f"{RAW_DIR}/{src['project']}-v{ver}"
        if glob.glob(f'{folder}/data.yaml'):
            print(f'✓ already downloaded (this Colab session): {name} v{ver}')
        else:
            print(f'↓ downloading {name} v{ver} ...')
            project.version(ver).download('yolov8', location=folder, overwrite=True)
        src['version'] = ver
        downloaded.append((src, folder))
    except Exception as e:
        print(f'!! {name} failed: {e!r}  (skipping this source)')
print(f'\n{len(downloaded)} of {len(SOURCES)} sources available')
""")

code(r"""
# 5. Show each source's classes and how they will be mapped. CHECK THIS OUTPUT.
import yaml

def read_names(folder):
    with open(f'{folder}/data.yaml') as f:
        names = yaml.safe_load(f)['names']
    if isinstance(names, dict):                       # {0: 'ball', 1: 'rim'} style
        names = [names[k] for k in sorted(names)]
    return list(names)

plans = []
for src, folder in downloaded:
    names = read_names(folder)
    remap = {}
    print(f"\n{src['project']} v{src['version']}:")
    for i, n in enumerate(names):
        explicit = n in src['class_map']
        target = src['class_map'][n] if explicit else fallback_map(n)
        remap[i] = TARGET_CLASSES.index(target) if target else None
        print(f"   {i:2d} {n!r:28} → {target or 'dropped'}{'' if explicit else '   (fallback rule)'}")
    provided = {TARGET_CLASSES[t] for t in remap.values() if t is not None}
    missing = [c for c in TARGET_CLASSES if c not in provided]
    if missing and REQUIRE_ALL_CLASSES:
        print(f"   ⚠ SKIPPED: this version has no {missing} labels (those objects would be unlabeled).")
        continue
    plans.append((src, folder, remap))
print(f"\nUsing {len(plans)} source(s): {[p[0]['project'] for p in plans]}")
""")

code(r"""
# 6. Merge into one YOLO dataset: images/{train,val,test} + labels/{train,val,test}.
import shutil, random
from collections import Counter
random.seed(0)

shutil.rmtree(WORK, ignore_errors=True)
for split in ('train', 'val', 'test'):
    os.makedirs(f'{WORK}/images/{split}', exist_ok=True)
    os.makedirs(f'{WORK}/labels/{split}', exist_ok=True)

SPLIT_DIRS = {'train': 'train', 'valid': 'val', 'val': 'val', 'test': 'test'}
IMG_EXT = ('.jpg', '.jpeg', '.png', '.bmp', '.webp')

def remap_label_file(path, remap):
    # Returns the converted YOLO lines (class cx cy w h) for our 2 classes.
    out = []
    if not os.path.exists(path):
        return out
    for line in open(path):
        parts = line.split()
        if len(parts) < 5:
            continue
        new_cls = remap.get(int(float(parts[0])))
        if new_cls is None:
            continue
        if len(parts) > 5:                       # polygon (segmentation) → bounding box
            xs = [float(v) for v in parts[1::2]]
            ys = [float(v) for v in parts[2::2]]
            cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
            w, h = max(xs) - min(xs), max(ys) - min(ys)
            out.append(f'{new_cls} {cx:.6f} {cy:.6f} {w:.6f} {h:.6f}')
        else:
            out.append(f'{new_cls} ' + ' '.join(parts[1:5]))
    return out

stats = Counter()
for src, folder, remap in plans:
    prefix = src['project'][:20]
    items = []   # (split, image path, label lines)
    for rf_split, our_split in SPLIT_DIRS.items():
        for img in sorted(glob.glob(f'{folder}/{rf_split}/images/*')):
            if not img.lower().endswith(IMG_EXT):
                continue
            stem = os.path.splitext(os.path.basename(img))[0]
            lines = remap_label_file(f'{folder}/{rf_split}/labels/{stem}.txt', remap)
            items.append((our_split, img, lines))

    # If a source has no validation images, move 10% of its train images to val.
    if not any(s == 'val' for s, _, _ in items):
        train_idx = [i for i, (s, _, _) in enumerate(items) if s == 'train']
        for i in random.sample(train_idx, max(1, len(train_idx) // 10)):
            items[i] = ('val',) + items[i][1:]

    labeled = [it for it in items if it[2]]
    background = [it for it in items if not it[2]]
    keep_bg = int(len(labeled) * MAX_BACKGROUND_FRACTION)
    background = random.sample(background, min(keep_bg, len(background)))

    to_copy = labeled + background
    for n_done, (split, img, lines) in enumerate(to_copy, 1):
        if n_done % 1000 == 0:
            print(f"   ... {n_done} / {len(to_copy)} images copied", flush=True)
        base = f"{prefix}_{os.path.splitext(os.path.basename(img))[0]}"
        ext = os.path.splitext(img)[1].lower()
        shutil.copy(img, f'{WORK}/images/{split}/{base}{ext}')
        with open(f'{WORK}/labels/{split}/{base}.txt', 'w') as f:
            f.write('\n'.join(lines) + ('\n' if lines else ''))
        stats[(split, 'images')] += 1
        for l in lines:
            stats[(split, TARGET_CLASSES[int(l.split()[0])])] += 1
    print(f"{src['project']}: {len(labeled)} labeled + {len(background)} background images kept")

with open(f'{WORK}/data.yaml', 'w') as f:
    yaml.safe_dump({'path': WORK, 'train': 'images/train', 'val': 'images/val', 'test': 'images/test',
                    'names': {i: n for i, n in enumerate(TARGET_CLASSES)}}, f, sort_keys=False)

with open(f'{WORK}/ATTRIBUTION.txt', 'w') as f:
    f.write(f'BenchWarmer dataset {DATASET_NAME} ({", ".join(TARGET_CLASSES)}) is built from these Roboflow Universe datasets:\n')
    for src, _, _ in plans:
        f.write(f"- {src['credit']} – {src['workspace']}/{src['project']} v{src['version']}\n")

print('\n split | images | ' + ' | '.join(f'{c} boxes' for c in TARGET_CLASSES))
for split in ('train', 'val', 'test'):
    print(f" {split:5} | {stats[(split,'images')]:6} | " + ' | '.join(f"{stats[(split, c)]:{len(c) + 6}}" for c in TARGET_CLASSES))
""")

code(r"""
# 7. Ball size check. The ball is the hard class because it is small; this shows how small.
import numpy as np
widths = []
for p in glob.glob(f'{WORK}/labels/train/*.txt'):
    for l in open(p):
        c, cx, cy, w, h = l.split()[:5]
        if c == '0':
            widths.append(float(w) * 320)   # ball width in pixels after resizing to 320
w = np.array(widths)
if len(w):
    print(f'ball boxes: {len(w)}   width at 320 px input → median {np.median(w):.1f} px, '
          f'10% are under {np.percentile(w,10):.1f} px, {np.mean(w < 8)*100:.0f}% under 8 px')
""")

code(r"""
# 8. Look at random training images with their boxes (orange = ball, cyan = rim, green = person). CHECK these.
import matplotlib.pyplot as plt
from PIL import Image, ImageDraw
imgs = random.sample(glob.glob(f'{WORK}/images/train/*'), 8)
fig, axes = plt.subplots(2, 4, figsize=(20, 10))
for ax, path in zip(axes.flat, imgs):
    im = Image.open(path).convert('RGB'); W, H = im.size; d = ImageDraw.Draw(im)
    stem = os.path.splitext(os.path.basename(path))[0]
    for l in open(f'{WORK}/labels/train/{stem}.txt'):
        c, cx, cy, w, h = [float(v) for v in l.split()[:5]]
        x0, y0 = (cx - w/2) * W, (cy - h/2) * H
        d.rectangle([x0, y0, x0 + w*W, y0 + h*H], outline={0: 'orange', 1: 'cyan', 2: 'lime'}.get(int(c), 'white'), width=4)
    ax.imshow(im); ax.set_title(stem[:40], fontsize=8); ax.axis('off')
plt.tight_layout(); plt.show()
""")

code(r"""
# 9. Save the merged dataset to Drive as one zip (02_train unzips it to fast local disk).
base = OUT_ZIP[:-4]
shutil.make_archive(base, 'zip', WORK)
print('saved', OUT_ZIP, f'({os.path.getsize(OUT_ZIP)/1e6:.0f} MB)')
""")

md(r"""
## Next
Paste the outputs of **step 5** (class mapping), **step 6** (counts table) and **step 7** (ball size)
to Claude Code, and say whether the boxes in **step 8** look right. Then run `02_train`.
""")

nb = {"cells": cells,
      "metadata": {"colab": {"provenance": []},
                   "kernelspec": {"display_name": "Python 3", "name": "python3"},
                   "language_info": {"name": "python"}},
      "nbformat": 4, "nbformat_minor": 0}
# Jupyter stores each cell's source as a list of lines.
for c in nb["cells"]:
    lines = c["source"].split("\n")
    c["source"] = [l + "\n" for l in lines[:-1]] + [lines[-1]]
json.dump(nb, open(sys.argv[1], "w", encoding="utf-8"), indent=1, ensure_ascii=False)
print("wrote", sys.argv[1], len(cells), "cells")
