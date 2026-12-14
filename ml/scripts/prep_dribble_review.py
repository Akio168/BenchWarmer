"""Builds the review zip for the dribble BALL detector (front camera, motion-blurred ball).

  python -I ml/scripts/prep_dribble_review.py

Reads the clean pictures the dribble recorder saved (test_videos/dribble_frames_1214/dribble_<ts>_frames/f<frame#>_bg.jpg, pulled from the
phone) and the recordings (test_videos/dribble/dribble_<ts>.csv). Pre-labels (YOLO txt, class 0 = ball):
  * the colour blob (the same idea as dribble/ColorBallFinder; the box covers the whole blurred smear), or
  * the YOLO box (>= 0.30) when it agrees with the blob (IoU > 0.3): it is tighter.
Pre-labels are only a starting point: the reviewer must fix the boxes (and add balls the colour misses, delete false ones such as a
leg or chin). One round is held out as validation (its file names start with val_). Writes ml/data/bw_dribble_v1_review.zip (git-ignored).
"""
import csv, glob, os, random, zipfile
import cv2
import numpy as np

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
FR = os.path.join(ROOT, "test_videos", "dribble_frames_1214")
CSV = os.path.join(ROOT, "test_videos", "dribble")
OUT = os.path.join(ROOT, "ml", "data")
ROUNDS = {"184736": 110, "184902": 50, "184929": 60, "185008": 50, "185058": 100}   # pictures per round
VAL = "185058"
random.seed(11)


def find(img, hlo=3, hhi=18, smin=100, vmin=100, W=160):
    """Same rules as ColorBallFinder.java."""
    h0, w0 = img.shape[:2]
    f = W / w0
    sm = cv2.resize(img, (W, int(h0 * f)), interpolation=cv2.INTER_AREA)
    hsv = cv2.cvtColor(sm, cv2.COLOR_BGR2HSV)
    m = ((hsv[:, :, 0] >= hlo) & (hsv[:, :, 0] <= hhi) & (hsv[:, :, 1] >= smin) & (hsv[:, :, 2] >= vmin)).astype(np.uint8)
    m = cv2.morphologyEx(m, cv2.MORPH_OPEN, np.ones((3, 3), np.uint8))
    m = cv2.morphologyEx(m, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))
    n, lab, st, cen = cv2.connectedComponentsWithStats(m)
    best = None
    for i in range(1, n):
        x, y, w, h, a = st[i]
        big, small = max(w, h), min(w, h)
        if a < 40 or big > 60 or small < 6:
            continue
        fill = a / (w * h)
        if small / big < 0.45 or fill < 0.40:
            continue
        sc = a * fill * (small / big)
        if best is None or sc > best[0]:
            best = (sc, x / f, y / f, (x + w) / f, (y + h) / f)
    return best


def iou(a, b):
    ix = max(0, min(a[2], b[2]) - max(a[0], b[0]))
    iy = max(0, min(a[3], b[3]) - max(a[1], b[1]))
    i = ix * iy
    return i / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - i + 1e-9)


def main():
    rows, files = [], []
    for ts, want in ROUNDS.items():
        yolo = {}
        for l in open(os.path.join(CSV, "dribble_20261214_%s.csv" % ts)):
            if l[0] == "#" or l.startswith("frame"):
                continue
            p = l.split(",")
            if len(p) >= 8 and p[2] == "0" and float(p[3]) >= 0.30:
                yolo.setdefault(int(p[0]), []).append((float(p[3]), *map(float, p[4:8])))
        pics = sorted(glob.glob(os.path.join(FR, "dribble_20261214_%s_frames" % ts, "*.jpg")))
        cand = []
        for pth in pics:
            fr = int(os.path.basename(pth)[1:7])
            img = cv2.imread(pth)
            b = find(img)
            y = max(yolo.get(fr, []), default=None)
            cand.append((pth, fr, img.shape, b, y))
        missed = [c for c in cand if c[4] is None]            # YOLO found nothing: the blurred ones we want
        found = [c for c in cand if c[4] is not None]
        random.shuffle(missed)
        random.shuffle(found)
        pick = missed[: int(want * 0.75)] + found[: want - min(len(missed), int(want * 0.75))]
        for pth, fr, shape, b, y in pick:
            h, w = shape[:2]
            box = None
            src = "none"
            if b is not None:
                box = b[1:5]
                src = "colour"
                if y is not None and iou(box, y[1:5]) > 0.3:
                    box = y[1:5]
                    src = "yolo+colour"
            split = "val" if ts == VAL else "train"
            name = "%s_%s_f%06d.jpg" % (split, ts, fr)
            lab = ""
            if box is not None:
                x1, y1, x2, y2 = [max(0.0, v) for v in box]
                x2, y2 = min(float(w), x2), min(float(h), y2)
                lab = "0 %.6f %.6f %.6f %.6f\n" % ((x1 + x2) / 2 / w, (y1 + y2) / 2 / h, (x2 - x1) / w, (y2 - y1) / h)
            files.append((name, pth, lab))
            rows.append((name, split, ts, fr, src, "yes" if y is not None else "no"))
    os.makedirs(OUT, exist_ok=True)
    zp = os.path.join(OUT, "bw_dribble_v1_review.zip")
    with zipfile.ZipFile(zp, "w", zipfile.ZIP_STORED) as z:
        for name, pth, lab in files:
            z.write(pth, "review/" + name)
            z.writestr("review/" + name.replace(".jpg", ".txt"), lab)
        z.writestr("review/classes.txt", "ball\n")
        z.writestr("review/manifest.csv", "file,split,round,frame,prelabel_source,yolo_found\n" + "".join(",".join(map(str, r)) + "\n" for r in rows))
    tr = sum(1 for r in rows if r[1] == "train")
    print("pictures:", len(rows), "train", tr, "val", len(rows) - tr)
    print("pre-label source:", {s: sum(1 for r in rows if r[4] == s) for s in ("yolo+colour", "colour", "none")})
    print("YOLO missed in:", sum(1 for r in rows if r[5] == "no"), "of", len(rows))
    print("zip MB: %.0f" % (os.path.getsize(zp) / 1e6), zp)


if __name__ == "__main__":
    main()
