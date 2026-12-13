"""Shared helpers for the session tools (make_review_sheet.py, ingest_labels.py). Run with `python -I`.

A "session" = one recording file written by the phone app: test_videos/sessions_*/session_YYYYMMDD_HHMMSS.csv (git-ignored).
Its "#shot,<attemptTime>,<resultTime>,<MAKE|MISS>,<reason>[,model=p[,model2=p]]" lines are the app's live verdicts; shot_no = the order of these lines.
"""
import csv
import re
from pathlib import Path

REPO = Path(__file__).resolve().parents[2]
TEST_VIDEOS = REPO / "test_videos"
LABELS_DIR = REPO / "docs" / "labels"
REGISTRY = REPO / "docs" / "sessions_registry.csv"
REGISTRY_FIELDS = ["session", "date", "view", "camera", "width", "csv_path", "label_file",
                   "score_offset", "video_offset", "own_makes", "own_attempts", "notes"]
TRUTH_VALUES = ("MAKE", "MISS", "NOT_A_SHOT")
VIEWS = ("side", "centre")
CAMERAS = ("sideline", "behind", "center")


def find_session_csv(name):
    """test_videos/**/<name>.csv (the name may be given with or without .csv)."""
    name = name[:-4] if name.endswith(".csv") else name
    hits = sorted(TEST_VIDEOS.glob("**/%s.csv" % name))
    hits = [h for h in hits if "review" not in h.parts]
    if len(hits) != 1:
        raise SystemExit("expected exactly one test_videos/**/%s.csv, found %d: %s" % (name, len(hits), hits))
    return hits[0]


def read_session(path):
    """-> dict(header=dict of the #source line, shots=[dict(attempt, result, verdict, reason, model_p)], labels={attempt: truth}, notes=[...])."""
    header, shots, labels, notes = {}, [], {}, []
    with open(path, encoding="utf-8") as f:
        for line in f:
            if line.startswith("#source="):
                for kv in line[1:].strip().split(","):
                    if "=" in kv:
                        k, v = kv.split("=", 1)
                        header[k] = v
            elif line.startswith("#shot,"):
                p = line.rstrip("\n").split(",")
                model_p = model2_p = None
                for extra in p[5:]:                       # ",model=p" (sim-trained) and ",model2=p" (shadow, real-trained) in any order
                    if extra.startswith("model2="):
                        model2_p = float(extra[7:])
                    elif extra.startswith("model="):
                        model_p = float(extra[6:])
                shots.append(dict(attempt=float(p[1]), result=float(p[2]), verdict=p[3], reason=p[4], model_p=model_p, model2_p=model2_p))
            elif line.startswith("#label,"):
                p = line.rstrip("\n").split(",")
                labels[round(float(p[1]), 3)] = p[2]            # the developer's own "Fix last" taps (last one wins)
            elif line.startswith("#note,"):
                notes.append(line[6:].strip())
    t0 = None
    with open(path, encoding="utf-8") as f:                       # time of the first frame, for "minutes into the recording"
        for line in f:
            if line[0] != "#" and not line.startswith("frame"):
                p = line.split(",")
                if len(p) > 2 and p[2] == "-1":
                    t0 = float(p[1])
                    break
    return dict(header=header, shots=shots, labels=labels, notes=notes, t0=t0)


def mmss(seconds):
    return "%02d:%04.1f" % (int(seconds // 60), seconds % 60)


def parse_mmss(text):
    if not text:
        return 0.0
    m, s = text.split(":")
    return int(m) * 60 + float(s)


def parse_score(text):
    """'1/3' -> (1, 3)."""
    if not text:
        return 0, 0
    a, b = text.split("/")
    return int(a), int(b)


def session_clock(name):
    """session_20261213_173538 -> (date 2026-12-13, seconds since midnight of 17:35:38)."""
    m = re.search(r"_(\d{4})(\d{2})(\d{2})_(\d{2})(\d{2})(\d{2})", name)
    if not m:
        return None, None
    y, mo, d, h, mi, s = map(int, m.groups())
    return "%04d-%02d-%02d" % (y, mo, d), h * 3600 + mi * 60 + s


def read_registry():
    if not REGISTRY.exists():
        return []
    with open(REGISTRY, encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def write_registry(rows):
    rows = sorted(rows, key=lambda r: r["session"])
    with open(REGISTRY, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=REGISTRY_FIELDS, lineterminator="\n")
        w.writeheader()
        w.writerows(rows)


def write_labels(path, truths, notes):
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["shot_no", "truth", "note"])
        for i, (t, n) in enumerate(zip(truths, notes), 1):
            w.writerow([i, t, n])
