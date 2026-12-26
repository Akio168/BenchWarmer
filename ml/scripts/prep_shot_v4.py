"""Builds the ball/rim retraining pictures from the clean frames of the 2026-12-26 court sessions, with pre-labels.

Run from the repo root:  python -I ml/scripts/prep_shot_v4.py
Needs: opencv-python, numpy, and test_videos/sessions_2026-12-26/ (recording CSVs + *_frames, pulled from the phone).

Pre-labels (YOLO txt, 0 = ball, 1 = rim)
 * rim: median of the app's rim detections within +-2 s, never across a camera move.
 * ball: the app's own detection when it has one that is not part of the still background; otherwise a "blob": pixels that differ from the
   background picture (median of nearby pictures, same camera position) and have the ball's colour. This is how balls the detector MISSED get a box.
Split: whole shots are held out for validation (file names start with val_), with a time buffer, so no training picture is a neighbour of one.
Output (git-ignored): ml/data/shot_v4/review/ (flat: jpg + txt + classes.txt + manifest.csv) and ml/data/bw_shot_v4_review.zip.
"""
import bisect, csv, glob, os, shutil, sys, zipfile
from pathlib import Path

import cv2
import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sessions_lib as L  # noqa: E402

DATA = L.REPO / "ml" / "data"
OUT = DATA / "shot_v4" / "review"
REC = L.TEST_VIDEOS / "sessions_2026-12-26"
MIN_SCORE, SURE_SCORE, BUFFER_S, CLIP_GAP_S = 0.35, 0.5, 3.0, 0.18

# short name, recording, screen-video offset (s), shots the developer listed as NOT detected (screen video times), counted shots held out
SESSIONS = [
    ("corner", "session_20261226_160731", 10.5, [], [4, 37, 40, 8, 19, 29, 46]),
    ("wing170", "session_20261226_154237", 11.4,
     ["04:30-04:34", "04:40-04:45", "07:32-07:37", "08:23-08:27", "09:10-09:15", "09:45-09:49", "11:22-11:25", "11:30-11:35", "11:42-11:46",
      "12:52-12:56", "05:41-05:45"], [1, 14, 24, 8, 30, 47]),                      # last window: a corner shot seen in the pictures
    ("wing90", "session_20261226_152755", 10.3,
     ["00:18-00:23", "02:35-02:40", "05:55-06:02", "06:40-06:46", "07:09-07:14", "07:45-07:49", "09:00-09:05", "09:30-09:37", "09:55-10:01",
      "11:30-11:35", "11:40-11:45"], [11, 33, 4, 22]),
]
HELD_MISSED = {"corner": [], "wing170": [0, 4, 8], "wing90": [0, 4, 7]}            # indexes into the lists above
QUOTA = {"rim": 300, "approach": 110, "other": 120, "empty": 40}                  # "missed" pictures are all taken


class Session:
    def __init__(self, short, name, offset, missed, held):
        self.short, self.name = short, name
        rec = L.read_session(REC / (name + ".csv"))
        self.shots, self.t0 = rec["shots"], rec["t0"]
        self.t, self.moving, self.balls, rims = {}, {}, {}, []
        with open(REC / (name + ".csv"), encoding="utf-8") as f:
            for line in f:
                if not line[0].isdigit():
                    continue
                p = line.strip().split(",")
                fr, t, cls, sc = int(p[0]), float(p[1]) - self.t0, int(p[2]), float(p[3])
                if cls == -1:
                    self.t[fr], self.moving[fr] = t, p[-1] != "0"
                elif sc >= MIN_SCORE:
                    box = tuple(map(float, p[4:8]))
                    if cls == 0:
                        self.balls.setdefault(fr, []).append((sc, box))
                    elif cls == 1:
                        rims.append((t, box))
        self.rims = sorted(rims)
        self.rim_t = [r[0] for r in self.rims]
        self.shot_time = [(s["attempt"] - self.t0, s["result"] - self.t0) for s in self.shots]

        def sec(v):
            m, s = v.split(":")
            return int(m) * 60 + float(s) - offset
        self.missed = [tuple(map(sec, w.split("-"))) for w in missed]
        self.held = [self.shot_time[n - 1] for n in held] + [self.missed[i] for i in HELD_MISSED[short]]

        pics = []
        for f in glob.glob(str(REC / (name + "_frames") / "*.jpg")):
            stem = os.path.basename(f)[1:-4]
            fr, kind = stem.split("_")
            fr = int(fr)
            if fr in self.t and not self.moving[fr]:
                pics.append(dict(s=self, frame=fr, t=self.t[fr], kind=kind, path=f))
        self.pics = sorted(pics, key=lambda p: p["t"])
        self.segment_camera()

    def rim_between(self, a, b):
        lo, hi = bisect.bisect_left(self.rim_t, a), bisect.bisect_right(self.rim_t, b)
        if hi - lo < 1:
            return None
        return tuple(float(np.median([self.rims[i][1][k] for i in range(lo, hi)])) for k in range(4))

    def segment_camera(self):
        """A new segment whenever the rim has moved by more than 6 px in the picture (camera moved)."""
        seg, ref = 0, None
        for p in self.pics:
            r = self.rim_between(p["t"] - 1.0, p["t"] + 1.0)
            if r is not None:
                c = ((r[0] + r[2]) / 2, (r[1] + r[3]) / 2)
                if ref is not None and max(abs(c[0] - ref[0]), abs(c[1] - ref[1])) > 6:
                    seg += 1
                    ref = c
                elif ref is None:
                    ref = c
            p["seg"], p["ref"] = seg, ref
        self.rim_segments = {}
        for p in self.pics:
            self.rim_segments.setdefault(p["seg"], []).append(p["t"])

    def rim_for(self, p):
        times = self.rim_segments[p["seg"]]
        return self.rim_between(max(times[0] - 0.5, p["t"] - 2.0), min(times[-1] + 0.5, p["t"] + 2.0))


_cache = {}


def read(path):
    if path not in _cache:
        _cache[path] = cv2.imread(path)
    return _cache[path]


def background(p):
    s = p["s"]
    near = [q for q in s.pics if q["seg"] == p["seg"] and q["kind"] == "bg" and abs(q["t"] - p["t"]) > 1.5]
    near.sort(key=lambda q: abs(q["t"] - p["t"]))
    if len(near) < 5:
        return None
    return np.median(np.stack([read(q["path"]) for q in near[:15]]), axis=0).astype(np.uint8)


def ball_colour(hsv):
    h, sat, v = hsv[..., 0], hsv[..., 1], hsv[..., 2]
    return ((h <= 17) | (h >= 168)) & (sat >= 85) & (v >= 35) & (v <= 235)


def blobs(img, bg):
    """Moving, ball-coloured, roughly round patches: [(quality, box)], best first. Also returns the foreground mask."""
    fg = cv2.absdiff(img, bg).max(axis=2) > 28
    hsv = cv2.cvtColor(img, cv2.COLOR_BGR2HSV)
    m = (fg & ball_colour(hsv)).astype(np.uint8) * 255
    m = cv2.morphologyEx(m, cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8))
    n, lab, st, _ = cv2.connectedComponentsWithStats(m)
    court = ball_colour(cv2.cvtColor(bg, cv2.COLOR_BGR2HSV))               # the red court has the ball's hue: wet patches on it are not balls
    out = []
    for i in range(1, n):
        x, y, w, h, area = st[i]
        if not (6 <= w <= 48 and 6 <= h <= 48 and area >= 22):
            continue
        aspect, fill = min(w, h) / max(w, h), area / float(w * h)
        if aspect < 0.5 or fill < 0.42:
            continue
        if court[lab == i].mean() > 0.35:
            continue
        sat = float(hsv[..., 1][lab == i].mean()) / 255
        out.append((aspect * fill * sat * min(1.0, area / 120.0), (x, y, x + w, y + h)))
    return sorted(out, reverse=True), fg


def fg_share(fg, box):
    x1, y1, x2, y2 = (max(0, int(round(v))) for v in box)
    part = fg[y1:y2, x1:x2]
    return float(part.mean()) if part.size else 0.0


def label(p):
    """-> (ball box or None, where it came from)."""
    if "lab" in p:
        return p["lab"]
    img, bg = read(p["path"]), background(p)
    app = sorted(p["s"].balls.get(p["frame"], []), reverse=True)
    if bg is None:
        res = (app[0][1], "app") if app and app[0][0] >= SURE_SCORE else (None, "none")
    else:
        found, fg = blobs(img, bg)
        good = [(sc, b) for sc, b in app if fg_share(fg, b) >= 0.15]        # a "ball" that is part of the still background is a false one
        if good:
            res = (good[0][1], "app")
        elif found and found[0][0] >= 0.12:
            x1, y1, x2, y2 = found[0][1]
            res = ((x1 - 1, y1 - 1, x2 + 1, y2 + 1), "blob")
        else:
            res = (None, "none")
    p["lab"] = res
    return res


def windows(s):
    """(start, end, held) for every shot: counted (attempt - 1.2 .. result + 0.6) and missed (the developer's window)."""
    all_events = [(a - 1.2, b + 0.6, (a, b) in s.held) for a, b in s.shot_time]
    all_events += [(a, b, (a, b) in s.held) for a, b in s.missed]
    return all_events


def split_of(p):
    """"val" inside a held-out shot, None inside the buffer around one (dropped), else "train"."""
    for a, b, held in windows(p["s"]):
        if held and a <= p["t"] <= b:
            return "val"
    for a, b, held in windows(p["s"]):
        if held and a - BUFFER_S <= p["t"] <= b + BUFFER_S:
            return None
    return "train"


def category(p):
    s, t = p["s"], p["t"]
    if any(a <= t <= b for a, b in s.missed):
        return "missed"
    for a, b in s.shot_time:
        if p["kind"] == "clip" and a - 0.3 <= t <= b + 0.2:
            return "rim"
        if p["kind"] == "clip" and a - 1.2 <= t < a - 0.3:
            return "approach"
    return "other"


def spread(cands, n, chosen_times):
    """n pictures evenly spread over the candidates (already in order of preference tiers), keeping CLIP_GAP_S between pictures."""
    out = []
    if not cands or n <= 0:
        return out
    step = max(1.0, len(cands) / float(n))
    order = [cands[int(i * step)] for i in range(min(n, len(cands))) if int(i * step) < len(cands)] + cands
    for p in order:
        if len(out) >= n:
            break
        key = p["s"].short
        times = chosen_times.setdefault(key, [])
        i = bisect.bisect_left(times, p["t"])
        if (i > 0 and p["t"] - times[i - 1] < CLIP_GAP_S) or (i < len(times) and times[i] - p["t"] < CLIP_GAP_S):
            continue
        times.insert(i, p["t"])
        out.append(p)
    return out


def main():
    sessions = [Session(*c) for c in SESSIONS]
    pools = {}
    for s in sessions:
        print("%s: %d usable pictures (%d clip, %d bg), camera positions %d" % (s.short, len(s.pics), sum(p["kind"] == "clip" for p in s.pics),
              sum(p["kind"] == "bg" for p in s.pics), len(s.rim_segments)))
        for p in s.pics:
            p["split"] = split_of(p)
            if p["split"]:
                pools.setdefault(category(p), []).append(p)
    print("candidates:", {k: len(v) for k, v in pools.items()})

    chosen, times = [], {}
    # every picture of a missed shot that shows a ball
    missed = [p for p in pools.get("missed", []) if label(p)[0] is not None]
    for p in missed:
        p["cat"] = "missed"
    chosen += missed
    for p in missed:
        bisect.insort(times.setdefault(p["s"].short, []), p["t"])
    # at the rim / on the way: two thirds where the app saw no ball
    for cat in ("rim", "approach"):
        pool = pools.get(cat, [])
        silent = [p for p in pool if not p["s"].balls.get(p["frame"])]
        seen = [p for p in pool if p["s"].balls.get(p["frame"])]
        got = spread(silent, QUOTA[cat] * 2 // 3, times)
        got += spread(seen, QUOTA[cat] - len(got), times)
        for p in got:
            p["cat"] = cat
        chosen += got
    # held / dribbled / rolling balls, and pictures without any ball
    other = pools.get("other", [])
    with_ball = spread([p for p in other[::3] if label(p)[0] is not None], QUOTA["other"], times)
    empty = spread([p for p in other[1::7] if label(p)[0] is None and not p["s"].balls.get(p["frame"])], QUOTA["empty"], times)
    for p in with_ball:
        p["cat"] = "other"
    for p in empty:
        p["cat"] = "empty"
    chosen += with_ball + empty

    if (OUT / "reviewed.txt").exists() and "--force" not in sys.argv:
        raise SystemExit("%s holds reviewed labels; rebuilding would delete them (pass --force to do it anyway)" % OUT)
    if OUT.exists():
        shutil.rmtree(OUT)
    OUT.mkdir(parents=True)
    rows = []
    for p in chosen:
        s = p["s"]
        img = read(p["path"])
        h, w = img.shape[:2]
        ball, source = label(p)
        rim = s.rim_for(p)
        lines = []
        for cls, box in ((1, rim), (0, ball)):
            if box is not None:
                x1, y1, x2, y2 = box
                lines.append("%d %.6f %.6f %.6f %.6f" % (cls, (x1 + x2) / 2 / w, (y1 + y2) / 2 / h, (x2 - x1) / w, (y2 - y1) / h))
        stem = "%s_%s_f%06d" % (p["split"], s.short, p["frame"])
        shutil.copy(p["path"], OUT / (stem + ".jpg"))
        (OUT / (stem + ".txt")).write_text("\n".join(lines) + "\n")
        rows.append(dict(file=stem + ".jpg", session=s.short, split=p["split"], category=p["cat"], ball=source,
                         video_time=L.mmss(p["t"] + dict((c[0], c[2]) for c in SESSIONS)[s.short]), has_rim=int(rim is not None)))
    rows.sort(key=lambda r: r["file"])
    (OUT / "classes.txt").write_text("ball\nrim\n")
    with open(OUT / "manifest.csv", "w", newline="") as f:
        wr = csv.DictWriter(f, fieldnames=list(rows[0]))
        wr.writeheader()
        wr.writerows(rows)
    zp = DATA / "bw_shot_v4_review.zip"
    with zipfile.ZipFile(zp, "w", zipfile.ZIP_STORED) as z:
        for f in sorted(OUT.iterdir()):
            z.write(f, "review/" + f.name)

    from collections import Counter
    print("\nchosen %d pictures" % len(rows))
    for key in ("category", "ball", "split", "session"):
        print(" ", key, dict(Counter(r[key] for r in rows)))
    print("  without a rim box:", sum(not r["has_rim"] for r in rows))
    print("%s: %.0f MB" % (zp, zp.stat().st_size / 1e6))


if __name__ == "__main__":
    main()
