"""Builds the shot-detector v3 dataset from the clean frames the app saved on the phone.

Run on the PC (phone connected, unlocked):  python -I ml/scripts/prep_v3_dataset.py [--no-pull]

Stages
 1. select  - choose a subset of frames per session (70 % "clip" frames near shots, 30 % "bg" frames, >= 0.3 s apart) and pull them with adb
 2. label   - pre-labels (YOLO txt: 0 ball, 1 rim) from the app's own recording CSV of the same session
 3. crops   - centre view only: the SAME native-resolution crop around the rim that the app feeds the 320 model (VisionPipeline.addRoiBalls)
 4. zips    - ml/data/bw_own_v3.zip (YOLO train/val) and ml/data/bw_own_v3_review.zip (flat, for Roboflow / CVAT)
Everything lands in ml/data/ (git-ignored). Needs: opencv-python, numpy.

Caveat: pre-labels only repeat what the app's detector already found (score >= 0.5). Missed balls (blurred, hidden, tiny at the centre)
are NOT labelled: add them by hand in the review step or with notebook 09_autolabel.
"""
import bisect, csv, os, random, re, shutil, statistics as st, subprocess, sys, zipfile
import cv2

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
OUT = os.path.join(ROOT, "ml", "data", "v3")
FRAMES = os.path.join(ROOT, "ml", "data", "v3_frames")
ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
PHONE = "/sdcard/Android/data/com.benchwarmer/files/sessions"
S05 = os.path.join(ROOT, "test_videos", "sessions_2026-12-06")     # the 2026-12-05 recordings (folder name is historical)
S07 = os.path.join(ROOT, "test_videos", "sessions_2026-12-07")

# (session, csv folder, view, split, budget). View = what the camera REALLY was (the recorded camera tag was wrong for some).
SESSIONS = [
    ("session_20261205_174623", S05, "centre", "train", 400),
    ("session_20261205_173640", S05, "centre", "train", 60),
    ("session_20261205_174215", S05, "centre", "train", 60),
    ("session_20261205_180751", S05, "side", "train", 500),        # recorded at 1280x960, tagged "center" by mistake
    ("session_20261207_185721", S07, "side", "val", 500),          # 640x480, tagged "behind" by mistake
    ("session_20261207_204537", S07, "centre", "val", 500),        # 1280x960
]
CLIP_SHARE, MIN_GAP_S, RIM_WINDOW_S, MIN_RIM_DETS, SCORE = 0.7, 0.3, 2.0, 3, 0.5
random.seed(7)


def read_session(path):
    t_of, balls, rims, shots, width, height = {}, {}, [], [], 640, 480
    with open(path, encoding="utf-8") as f:
        for line in f:
            if line.startswith("#source"):
                for kv in line.strip().lstrip("#").split(","):
                    if kv.startswith("width="): width = int(kv[6:])
                    if kv.startswith("height="): height = int(kv[7:])
                continue
            if line.startswith("#shot,"):
                p = line.strip().split(",")
                shots.append((float(p[1]), float(p[2])))
                continue
            if line[0] == "#" or line.startswith("frame"):
                continue
            p = line.split(",")
            if len(p) < 8: continue
            fr, t, cls, sc = int(p[0]), float(p[1]), int(p[2]), float(p[3])
            if cls == -1:
                t_of[fr] = t
            elif sc >= SCORE:
                box = tuple(map(float, p[4:8]))
                if cls == 0: balls.setdefault(fr, []).append((sc, box))
                elif cls == 1: rims.append((t, box))
    rims.sort()
    return t_of, balls, rims, shots, width, height


def rim_near(rims, rim_t, t):
    lo, hi = bisect.bisect_left(rim_t, t - RIM_WINDOW_S), bisect.bisect_right(rim_t, t + RIM_WINDOW_S)
    near = [rims[i][1] for i in range(lo, hi)]
    if len(near) < MIN_RIM_DETS: return None
    return tuple(st.median(b[k] for b in near) for k in range(4))


def phone_frames(session):
    ls = subprocess.run([ADB, "shell", "ls", f"{PHONE}/{session}_frames"], capture_output=True, text=True).stdout.split()
    out = []
    for name in ls:
        m = re.match(r"f(\d+)_(clip|bg)\.jpg$", name)
        if m: out.append((int(m.group(1)), m.group(2), name))
    return out


def pick(cands, n, t_of):
    """Random choice of n frames from cands [(frame, kind, name)], at least MIN_GAP_S apart."""
    random.shuffle(cands)
    chosen, times = [], []
    for c in cands:
        t = t_of.get(c[0])
        if t is None: continue
        i = bisect.bisect_left(times, t)
        if (i > 0 and t - times[i - 1] < MIN_GAP_S) or (i < len(times) and times[i] - t < MIN_GAP_S): continue
        times.insert(i, t); chosen.append(c)
        if len(chosen) >= n: break
    return chosen


def select_and_pull(pull):
    manifest = []
    for session, folder, view, split, budget in SESSIONS:
        t_of, balls, rims, shots, w, h = read_session(os.path.join(folder, session + ".csv"))
        rim_t = [r[0] for r in rims]
        files = phone_frames(session)
        def phase(t):
            for a, b in shots:
                if a - 1.2 <= t <= b + 0.4: return "before" if t < a else ("flight" if t <= b else "after")
            return "bg"
        clips = [f for f in files if f[1] == "clip" and f[0] in t_of and phase(t_of[f[0]]) != "bg" and rim_near(rims, rim_t, t_of[f[0]])]
        bgs = [f for f in files if f[1] == "bg" and f[0] in t_of and rim_near(rims, rim_t, t_of[f[0]])]
        chosen = pick(clips, int(budget * CLIP_SHARE), t_of) + pick(bgs, int(budget * (1 - CLIP_SHARE)), t_of)
        dst = os.path.join(FRAMES, session)
        os.makedirs(dst, exist_ok=True)
        for fr, kind, name in chosen:
            local = os.path.join(dst, name)
            if pull and not os.path.exists(local):
                subprocess.run([ADB, "pull", f"{PHONE}/{session}_frames/{name}", local], capture_output=True)
            if os.path.exists(local):
                manifest.append(dict(session=session, view=view, split=split, name=name, frame=fr, t=t_of[fr], w=w, h=h,
                                     phase=phase(t_of[fr]) if kind == "clip" else "bg",
                                     rim=rim_near(rims, rim_t, t_of[fr]), balls=[b for _, b in balls.get(fr, [])]))
        print(f"{session} ({view}, {split}): phone has {len(files)} pics, candidates clip {len(clips)} / bg {len(bgs)}, selected {len(chosen)}")
    return manifest


def yolo_line(cls, box, w, h):
    x1, y1, x2, y2 = box
    return f"{cls} {(x1 + x2) / 2 / w:.6f} {(y1 + y2) / 2 / h:.6f} {(x2 - x1) / w:.6f} {(y2 - y1) / h:.6f}"


def clip_box(box, x0, y0, w, h):
    """Box in crop coordinates, or None if less than half of it lies inside the crop."""
    x1, y1, x2, y2 = box[0] - x0, box[1] - y0, box[2] - x0, box[3] - y0
    area = max(1e-6, (x2 - x1) * (y2 - y1))
    cx1, cy1, cx2, cy2 = max(0, x1), max(0, y1), min(w, x2), min(h, y2)
    if cx2 <= cx1 or cy2 <= cy1 or (cx2 - cx1) * (cy2 - cy1) < 0.5 * area: return None
    return (cx1, cy1, cx2, cy2)


def rim_crop(rim, uw, uh):
    """Exactly VisionPipeline.addRoiBalls: width max(320 * scale, 8 x rim width), height 0.75 x width, centred 0.35 h below the rim centre."""
    scale = uw / 1280.0
    rw = rim[2] - rim[0]
    w = min(uw, max(320 * scale, 8 * rw)); h = min(uh, 0.75 * w)
    cx = (rim[0] + rim[2]) / 2; cy = (rim[1] + rim[3]) / 2 + 0.35 * h
    x0 = int(max(0, min(uw - w, cx - w / 2))); y0 = int(max(0, min(uh - h, cy - h / 2)))
    return x0, y0, int(w), int(h)


def build(manifest):
    if os.path.isdir(OUT): shutil.rmtree(OUT)
    rows = []
    for m in manifest:
        img = cv2.imread(os.path.join(FRAMES, m["session"], m["name"]))
        if img is None: continue
        ih, iw = img.shape[:2]
        if (iw, ih) != (m["w"], m["h"]):
            sx, sy = iw / m["w"], ih / m["h"]       # recording said another size than the JPEG: scale the boxes
            m["rim"] = (m["rim"][0] * sx, m["rim"][1] * sy, m["rim"][2] * sx, m["rim"][3] * sy)
            m["balls"] = [(b[0] * sx, b[1] * sy, b[2] * sx, b[3] * sy) for b in m["balls"]]
        stem = f'{m["session"][8:]}_{m["name"][:-4]}'
        variants = [("full", img, 0, 0, m["rim"], m["balls"])]
        if m["view"] == "centre":
            x0, y0, cw, ch = rim_crop(m["rim"], iw, ih)
            variants.append(("crop", img[y0:y0 + ch, x0:x0 + cw], x0, y0, None, None))
        for kind, pic, x0, y0, _, _ in variants:
            ph, pw = pic.shape[:2]
            rim = m["rim"] if kind == "full" else clip_box(m["rim"], x0, y0, pw, ph)
            balls = m["balls"] if kind == "full" else [b for b in (clip_box(b, x0, y0, pw, ph) for b in m["balls"]) if b]
            if kind == "full": lab = [yolo_line(1, rim, pw, ph)] + [yolo_line(0, b, pw, ph) for b in balls]
            else: lab = ([yolo_line(1, rim, pw, ph)] if rim else []) + [yolo_line(0, b, pw, ph) for b in balls]
            name = f"{stem}_{kind}"
            d = os.path.join(OUT, "images", m["split"]); os.makedirs(d, exist_ok=True)
            cv2.imwrite(os.path.join(d, name + ".jpg"), pic, [cv2.IMWRITE_JPEG_QUALITY, 82])
            d = os.path.join(OUT, "labels", m["split"]); os.makedirs(d, exist_ok=True)
            open(os.path.join(d, name + ".txt"), "w").write("\n".join(lab) + ("\n" if lab else ""))
            rows.append(dict(file=name + ".jpg", session=m["session"], view=m["view"], kind=kind, split=m["split"], phase=m["phase"],
                             has_rim=int(rim is not None), n_ball=len(balls), width=pw, height=ph))
    open(os.path.join(OUT, "data.yaml"), "w").write("path: .\ntrain: images/train\nval: images/val\nnames:\n  0: ball\n  1: rim\n")
    with open(os.path.join(OUT, "manifest.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
    return rows


def zips(rows):
    zp = os.path.join(ROOT, "ml", "data", "bw_own_v3.zip")
    with zipfile.ZipFile(zp, "w", zipfile.ZIP_STORED) as z:
        for dp, _, fs in os.walk(OUT):
            for f in fs:
                z.write(os.path.join(dp, f), os.path.relpath(os.path.join(dp, f), OUT))
    rp = os.path.join(ROOT, "ml", "data", "bw_own_v3_review.zip")
    with zipfile.ZipFile(rp, "w", zipfile.ZIP_STORED) as z:               # flat: images + labels side by side (Roboflow / CVAT import)
        for r in rows:
            z.write(os.path.join(OUT, "images", r["split"], r["file"]), "review/" + r["file"])
            z.write(os.path.join(OUT, "labels", r["split"], r["file"][:-4] + ".txt"), "review/" + r["file"][:-4] + ".txt")
        z.writestr("review/classes.txt", "ball\nrim\n")
        z.write(os.path.join(OUT, "manifest.csv"), "review/manifest.csv")
    return zp, rp


if __name__ == "__main__":
    manifest = select_and_pull(pull="--no-pull" not in sys.argv)
    rows = build(manifest)
    zp, rp = zips(rows)
    print(f"\nframes pulled: {len(manifest)}; images written (full + crops): {len(rows)}")
    import collections
    c = collections.defaultdict(lambda: [0, 0, 0, 0])
    for r in rows:
        k = (r["split"], r["view"], r["kind"]); c[k][0] += 1; c[k][1] += r["has_rim"]; c[k][2] += int(r["n_ball"] > 0); c[k][3] += r["n_ball"]
    print(f'{"split":6} {"view":7} {"kind":5} {"images":>6} {"with rim":>9} {"with ball":>10} {"ball boxes":>11}')
    for k, v in sorted(c.items()):
        print(f"{k[0]:6} {k[1]:7} {k[2]:5} {v[0]:6} {v[1]:9} {v[2]:10} {v[3]:11}")
    print(f"\n{zp}: {os.path.getsize(zp) / 1e6:.0f} MB\n{rp}: {os.path.getsize(rp) / 1e6:.0f} MB")
