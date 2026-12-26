"""Check the ball boxes of the retraining pictures, on this PC (nothing is uploaded).

  python -I ml/scripts/review_labels.py            (from the repo root; continues where you stopped)

In the window (click it first):
  drag with the left mouse button   draw the ball box (replaces the old one)
  X                                 no ball in this picture (delete the box)
  SPACE or D                        this picture is right -> next
  A                                 back
  Q or closing the window           save and quit
Green = ball, yellow = rim (not edited here). The corner picture is a magnifier that follows the mouse.
Order: validation pictures first (they decide the honest result), pictures without a box first.
"""
import sys
import zipfile
from pathlib import Path

import cv2
import numpy as np

REPO = Path(__file__).resolve().parents[2]
FOLDER = REPO / "ml" / "data" / "shot_v4" / "review"
ZIP = REPO / "ml" / "data" / "bw_shot_v4_reviewed.zip"
SCALE, WINDOW = 1.5, "ball boxes"


def load(txt):
    """-> (ball box or None, other lines). Boxes are (x1, y1, x2, y2) in 0..1."""
    ball, others = None, []
    for line in txt.read_text().splitlines():
        p = line.split()
        if len(p) != 5:
            continue
        if p[0] == "0":
            x, y, w, h = map(float, p[1:])
            ball = (x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        else:
            others.append(line)
    return ball, others


def save(txt, ball, others):
    lines = list(others)
    if ball is not None:
        x1, y1, x2, y2 = ball
        lines.append("0 %.6f %.6f %.6f %.6f" % ((x1 + x2) / 2, (y1 + y2) / 2, x2 - x1, y2 - y1))
    txt.write_text("\n".join(lines) + "\n")


def order(folder):
    def key(p):
        return (not p.name.startswith("val_"), load(p.with_suffix(".txt"))[0] is not None, p.name)
    return sorted(folder.glob("*.jpg"), key=key)


def export():
    with zipfile.ZipFile(ZIP, "w", zipfile.ZIP_STORED) as z:
        for f in sorted(FOLDER.iterdir()):
            z.write(f, "review/" + f.name)


def main():
    if not FOLDER.is_dir():
        raise SystemExit("%s not found: run ml/scripts/prep_shot_v4.py first" % FOLDER)
    done_file = FOLDER / "reviewed.txt"
    done = set(done_file.read_text().split()) if done_file.exists() else set()
    listing = FOLDER / "order.txt"                    # fixed once, so that editing boxes does not shuffle the order
    if not listing.exists():
        listing.write_text("\n".join(p.name for p in order(FOLDER)))
    files = [FOLDER / n for n in listing.read_text().split()]
    i = next((k for k, f in enumerate(files) if f.name not in done), 0)

    mouse = dict(start=None, now=(0, 0), box=None)

    def on_mouse(event, x, y, flags, _):
        mouse["now"] = (x, y)
        if event == cv2.EVENT_LBUTTONDOWN:
            mouse["start"] = (x, y)
        elif event == cv2.EVENT_LBUTTONUP and mouse["start"]:
            x0, y0 = mouse["start"]
            mouse["start"] = None
            if abs(x - x0) >= 4 and abs(y - y0) >= 4:          # a click without dragging is not a box
                mouse["box"] = (min(x, x0), min(y, y0), max(x, x0), max(y, y0))

    cv2.namedWindow(WINDOW, cv2.WINDOW_AUTOSIZE)
    cv2.setMouseCallback(WINDOW, on_mouse)
    while 0 <= i < len(files):
        path = files[i]
        txt = path.with_suffix(".txt")
        img = cv2.imread(str(path))
        big = cv2.resize(img, None, fx=SCALE, fy=SCALE, interpolation=cv2.INTER_CUBIC)
        h, w = big.shape[:2]
        mouse["box"] = None
        while True:
            ball, others = load(txt)
            if mouse["box"]:
                x1, y1, x2, y2 = mouse["box"]
                ball = (max(0, x1) / w, max(0, y1) / h, min(w, x2) / w, min(h, y2) / h)
                save(txt, ball, others)
                mouse["box"] = None
            view = big.copy()
            for line in others:
                _, x, y, bw, bh = line.split()
                x, y, bw, bh = float(x) * w, float(y) * h, float(bw) * w, float(bh) * h
                cv2.rectangle(view, (int(x - bw / 2), int(y - bh / 2)), (int(x + bw / 2), int(y + bh / 2)), (0, 255, 255), 1)
            if ball is not None:
                cv2.rectangle(view, (int(ball[0] * w), int(ball[1] * h)), (int(ball[2] * w), int(ball[3] * h)), (0, 255, 0), 1)
            mx, my = mouse["now"]
            if mouse["start"]:
                cv2.rectangle(view, mouse["start"], (mx, my), (255, 255, 255), 1)
            pad = np.pad(view, ((30, 30), (30, 30), (0, 0)))
            zoom = cv2.resize(pad[my:my + 60, mx:mx + 60], (240, 240), interpolation=cv2.INTER_NEAREST)
            cv2.drawMarker(zoom, (120, 120), (255, 255, 255), cv2.MARKER_CROSS, 16, 1)
            left = 0 if mx > w / 2 else w - 240
            view[h - 240:h, left:left + 240] = zoom
            text = "%d/%d  %s  checked %d%s" % (i + 1, len(files), path.name, len(done), "" if ball is not None else "  [NO BALL BOX]")
            cv2.putText(view, text, (8, 22), cv2.FONT_HERSHEY_SIMPLEX, 0.6, (0, 0, 0), 3)
            cv2.putText(view, text, (8, 22), cv2.FONT_HERSHEY_SIMPLEX, 0.6, (0, 255, 255), 1)
            cv2.imshow(WINDOW, view)
            key = cv2.waitKey(30) & 0xFF
            if key in (ord("q"), 27) or cv2.getWindowProperty(WINDOW, cv2.WND_PROP_VISIBLE) < 1:
                i = -1
                break
            if key == ord("x"):
                save(txt, None, others)
            elif key in (ord(" "), ord("d")):
                done.add(path.name)
                done_file.write_text("\n".join(sorted(done)))
                i += 1
                break
            elif key == ord("a") and i > 0:
                i -= 1
                break
    cv2.destroyAllWindows()
    export()
    print("checked %d of %d pictures; saved %s" % (len(done), len(files), ZIP))


if __name__ == "__main__":
    sys.exit(main())
