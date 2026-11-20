"""Generates ml/notebooks/05_video_detections.ipynb."""
import json, sys

cells = []
def md(t): cells.append({"cell_type": "markdown", "metadata": {}, "source": t.strip("\n")})
def code(t): cells.append({"cell_type": "code", "execution_count": None, "metadata": {}, "outputs": [], "source": t.strip("\n")})

md(r"""
# 05 – Run the phone model over test videos → per-frame detections (Phase 3)

Runs the **same INT8 `.tflite` the phone uses** over shooting videos, sampled at **15 FPS**
(like the phone), and saves every ball/rim box to a small CSV per video in Google Drive.
Claude Code then replays those CSVs through the Java tracker + make/miss logic on the PC.

The test videos are downloaded from public GitHub repos into this Colab session only
(they have no licence: private testing only – they are not saved to Drive or committed).

Runtime: **CPU** is enough (a few minutes). Runtime → **Run all**.
""")

code(r"""
# 1. Mount Drive, paths.
from google.colab import drive
drive.mount('/content/drive')
import os
DRIVE_ROOT = '/content/drive/MyDrive/BenchWarmer'
TAG        = 'ballrimperson_v2'                      # v1 was 'ballrim_v1'
MODEL      = f'{DRIVE_ROOT}/models/{TAG}/yolo26n_320_{TAG}_int8.tflite'
OUT_DIR    = f'{DRIVE_ROOT}/datasets/video_detections/{TAG}_320'
VID_DIR    = '/content/test_videos'
os.makedirs(OUT_DIR, exist_ok=True); os.makedirs(VID_DIR, exist_ok=True)
assert os.path.exists(MODEL), 'model not found – run 03_export first'
""")

code(r"""
# 2. Test videos (fixed camera, amateur shooting). Ground truth for the labelled ones is in
#    the file name, e.g. three_score_two_miss = 3 makes, 2 misses.
CHONYY = 'https://raw.githubusercontent.com/chonyy/basketball-shot-detection/master/sample'
VIDEOS = {
    'chonyy_one_score_one_miss':   f'{CHONYY}/one_score_one_miss.mp4',
    'chonyy_two_score_two_miss':   f'{CHONYY}/two_score_two_miss.mp4',
    'chonyy_three_score_two_miss': f'{CHONYY}/three_score_two_miss.mp4',
    'chonyy_raw3':                 f'{CHONYY}/raw3.mp4',
    'chonyy_raw5':                 f'{CHONYY}/raw5.mp4',
    'avishah3_video_test_5': 'https://raw.githubusercontent.com/avishah3/AI-Basketball-Shot-Detection-Tracker/master/video_test_5.mp4',
}
import urllib.request
for name, url in VIDEOS.items():
    path = f'{VID_DIR}/{name}.mp4'
    if not os.path.exists(path):
        urllib.request.urlretrieve(url, path)
    print(f'{name:30} {os.path.getsize(path)/1e6:5.1f} MB')
""")

code(r"""
# 3. Install Ultralytics (runs the .tflite with the same letterbox + decoding as training).
%pip install -q -U ultralytics
from ultralytics import YOLO
model = YOLO(MODEL, task='detect')
""")

code(r"""
# 4. Detect. Keeps every Nth frame so the effective rate is ~15 FPS like the phone, and saves
#    boxes down to a LOW confidence (0.20) so the Java side can try different thresholds.
#    CSV columns: frame (index in the original video), t (seconds), cls (0 ball / 1 rim),
#    score, x1, y1, x2, y2 (pixels of the original frame), plus a header row with frame size.
import cv2, csv, time
TARGET_FPS, CONF, IMGSZ = 15, 0.20, 320

for name in VIDEOS:
    out = f'{OUT_DIR}/{name}.csv'
    if os.path.exists(out):
        print('skip (done):', name); continue
    cap = cv2.VideoCapture(f'{VID_DIR}/{name}.mp4')
    fps = cap.get(cv2.CAP_PROP_FPS) or 30
    w, h = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH)), int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    step = max(1, round(fps / TARGET_FPS))
    rows, i, kept, t0 = [], 0, 0, time.time()
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        if i % step == 0:
            r = model.predict(frame, imgsz=IMGSZ, conf=CONF, verbose=False)[0]
            for b in r.boxes:
                x1, y1, x2, y2 = (float(v) for v in b.xyxy[0])
                rows.append([i, round(i / fps, 4), int(b.cls), round(float(b.conf), 4),
                             round(x1, 1), round(y1, 1), round(x2, 1), round(y2, 1)])
            kept += 1
        i += 1
    with open(out + '.tmp', 'w', newline='') as f:
        wr = csv.writer(f)
        wr.writerow([f'#width={w}', f'height={h}', f'fps={fps:.2f}', f'step={step}', f'frames={i}'])
        wr.writerow(['frame', 't', 'cls', 'score', 'x1', 'y1', 'x2', 'y2'])
        wr.writerows(rows)
    os.replace(out + '.tmp', out)       # only a complete file gets the final name
    n_ball = sum(1 for r in rows if r[2] == 0); n_rim = sum(1 for r in rows if r[2] == 1)
    print(f'{name:30} {kept:5} frames  ball boxes {n_ball:5}  rim boxes {n_rim:5}  ({time.time()-t0:.0f} s)')
""")

code(r"""
# 5. Summary: in how many processed frames was a ball / rim found (at the app's 0.35 threshold)?
import pandas as pd
for name in VIDEOS:
    df = pd.read_csv(f'{OUT_DIR}/{name}.csv', comment='#')
    frames = df['frame'].nunique()
    d = df[df.score >= 0.35]
    print(f"{name:30} frames with ball: {d[d.cls==0].frame.nunique():4}   with rim: {d[d.cls==1].frame.nunique():4}"
          f"   median ball width {d[d.cls==0].eval('x2-x1').median():.0f}px  rim width {d[d.cls==1].eval('x2-x1').median():.0f}px")
""")

md(r"""
## Next
Tell Claude Code it's done – Claude reads the CSVs from Drive and replays them through the
Java shot logic. You can then delete the local copies of the test videos.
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
