"""Makes the review sheet the developer fills in after a court session.

  python -I ml/scripts/make_review_sheet.py session_20261213_173538 [--video-offset 04:32] [--score-offset 1/3] [--out sheet.csv]

One row per shot the app counted (the "#shot" lines, in order = shot_no). The developer fills YOUR_ANSWER (MAKE / MISS / NOT_A_SHOT) and
YOUR_NOTE, saves it (csv or xlsx), then runs ingest_labels.py. Optional columns:
  --video-offset  where the recording starts inside the screen video (mm:ss) -> video_time column
  --score-offset  the score card already showed this many makes/attempts when the recording started (e.g. 1/3 when the model was switched
                  mid-video and the card carried over) -> score_card_in_video column
The score card follows the app's own corrections ("Fix last" taps are '#label' lines in the recording).
Default output: test_videos/review_sheets/<session>_to_label.csv (git-ignored).
"""
import argparse
import csv
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sessions_lib as L  # noqa: E402


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("session")
    ap.add_argument("--video-offset", default="")
    ap.add_argument("--score-offset", default="")
    ap.add_argument("--out", default="")
    a = ap.parse_args()

    path = L.find_session_csv(a.session)
    name = path.stem
    s = L.read_session(path)
    if not s["shots"]:
        raise SystemExit("%s has no '#shot' lines (no shots to label)" % path)
    date, clock = L.session_clock(name)
    voff = L.parse_mmss(a.video_offset) if a.video_offset else None
    mk0, att0 = L.parse_score(a.score_offset)
    show_score = bool(a.score_offset)
    makes, atts = 0, 0
    rows = []
    for i, sh in enumerate(s["shots"], 1):
        before = "%d/%d" % (makes + mk0, atts + att0)
        fixed = s["labels"].get(round(sh["attempt"], 3))
        shown = fixed if fixed else sh["verdict"]
        if shown != "NOSHOT":
            atts += 1
            makes += 1 if shown == "MAKE" else 0
        after = "%d/%d" % (makes + mk0, atts + att0)
        rec = sh["attempt"] - s["t0"]
        row = {"shot_no": i, "rec_time_mm:ss": L.mmss(rec)}
        if clock is not None:
            t = clock + rec
            row["wall_clock"] = "%02d:%02d:%02d" % (t // 3600 % 24, t // 60 % 60, t % 60)
        if voff is not None:
            row["video_time_mm:ss"] = L.mmss(voff + rec)
        if show_score or fixed:
            row["score_card_in_video"] = "%s -> %s" % (before, after)
        row.update({"app_said": sh["verdict"], "fixed_in_app": fixed or "", "reason": sh["reason"],
                    "model_make_prob": "" if sh["model_p"] is None else "%.3f" % sh["model_p"],
                    "shot_len_s": "%.1f" % (sh["result"] - sh["attempt"]),
                    "YOUR_ANSWER (MAKE/MISS/NOT_A_SHOT)": "", "YOUR_NOTE": ""})
        rows.append(row)
    fields = []
    for r in rows:
        for k in r:
            if k not in fields:
                fields.append(k)
    out = Path(a.out) if a.out else L.TEST_VIDEOS / "review_sheets" / (name + "_to_label.csv")
    out.parent.mkdir(parents=True, exist_ok=True)
    with open(out, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=fields)
        w.writeheader()
        w.writerows(rows)
    print("wrote %s (%d shots, camera tag in the recording: %s, width %s)" % (out, len(rows), s["header"].get("camera"), s["header"].get("width")))
    print("final app score: %d/%d" % (makes + mk0, atts + att0))


if __name__ == "__main__":
    main()
