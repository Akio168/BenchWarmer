"""Turns a labelled review sheet into the standard label file + a registry row (one step after a court session).

  python -I ml/scripts/ingest_labels.py <sheet.xlsx|sheet.csv> --session session_20261213_173538 --view side --camera sideline \
        [--own-makes 38 --own-attempts 55] [--score-offset 1/3] [--video-offset 04:32] [--notes "20 min sideline"] [--replace]

Writes docs/labels/<session>_labels.csv (shot_no, truth, note) and adds/updates the row in docs/sessions_registry.csv.
--camera is the placement the replay must use (the recording's own tag is sometimes wrong), --view groups sessions in the scoreboard (side | centre).
Refuses: unknown session file, a sheet whose number of shots differs from the '#shot' lines, shot_no not 1..N in order, empty or unknown answers.

Special form for the first (2026-12-05) labels, which are keyed by attempt time instead of shot_no:
  ... --by-time-key --view-filter middle docs/real_session_labels_2026-12-05.csv --session ...
"""
import argparse
import csv
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sessions_lib as L  # noqa: E402


def read_sheet(path):
    path = Path(path)
    if path.suffix.lower() in (".xlsx", ".xlsm"):
        import openpyxl
        ws = openpyxl.load_workbook(path, data_only=True).active
        rows = [list(r) for r in ws.iter_rows(values_only=True)]
        head = [str(h).strip() if h is not None else "" for h in rows[0]]
        return [dict(zip(head, r)) for r in rows[1:] if any(c is not None for c in r)]
    with open(path, encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def pick(row, *prefixes):
    for k in row:
        if k and any(k.startswith(p) for p in prefixes):
            return row[k]
    return None


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("sheet")
    ap.add_argument("--session", required=True)
    ap.add_argument("--view", required=True, choices=L.VIEWS)
    ap.add_argument("--camera", required=True, choices=L.CAMERAS)
    ap.add_argument("--own-makes", default="")
    ap.add_argument("--own-attempts", default="")
    ap.add_argument("--score-offset", default="")
    ap.add_argument("--video-offset", default="")
    ap.add_argument("--notes", default="")
    ap.add_argument("--replace", action="store_true", help="overwrite an existing label file / registry row")
    ap.add_argument("--by-time-key", action="store_true", help="rows carry attempt_time_key instead of shot_no")
    ap.add_argument("--view-filter", default="", help="with --by-time-key: only rows whose first column 'view' equals this")
    a = ap.parse_args()

    path = L.find_session_csv(a.session)
    name = path.stem
    s = L.read_session(path)
    n = len(s["shots"])
    if n == 0:
        raise SystemExit("%s has no '#shot' lines: nothing to label" % path)
    sheet = read_sheet(a.sheet)

    truths, notes = [None] * n, [""] * n
    if a.by_time_key:
        keyed = {}
        for r in sheet:
            if a.view_filter and str(r.get("view", "")).strip() != a.view_filter:
                continue
            keyed[float(pick(r, "attempt_time_key"))] = r
        for i, sh in enumerate(s["shots"]):
            hit = [r for k, r in keyed.items() if abs(k - sh["attempt"]) < 0.01]
            if len(hit) != 1:
                raise SystemExit("shot %d (attempt %.3f) matches %d label rows (need exactly 1)" % (i + 1, sh["attempt"], len(hit)))
            truths[i] = str(pick(hit[0], "YOUR_ANSWER", "truth") or "").strip().upper()
            notes[i] = str(pick(hit[0], "YOUR_NOTE", "your_notes", "note") or "").strip()
    else:
        if len(sheet) != n:
            raise SystemExit("the sheet has %d rows but %s has %d '#shot' lines: wrong sheet or wrong session?" % (len(sheet), name, n))
        for i, r in enumerate(sheet):
            no = pick(r, "shot_no")
            if no is None or int(float(no)) != i + 1:
                raise SystemExit("row %d: shot_no is %r, expected %d (keep the rows in order, do not sort)" % (i + 1, no, i + 1))
            truths[i] = str(pick(r, "YOUR_ANSWER", "truth") or "").strip().upper()
            notes[i] = str(pick(r, "YOUR_NOTE", "note") or "").strip()

    bad = [(i + 1, t) for i, t in enumerate(truths) if t not in L.TRUTH_VALUES]
    if bad:
        raise SystemExit("empty or unknown answers (allowed: MAKE, MISS, NOT_A_SHOT) in shots: %s" % bad[:15])

    label_file = L.LABELS_DIR / (name + "_labels.csv")
    if label_file.exists() and not a.replace:
        raise SystemExit("%s already exists (use --replace to overwrite)" % label_file)
    reg = [r for r in L.read_registry() if r["session"] != name]
    if len(reg) != len(L.read_registry()) and not a.replace:
        raise SystemExit("%s is already in the registry (use --replace)" % name)

    L.write_labels(label_file, truths, notes)
    date, _ = L.session_clock(name)
    reg.append({"session": name, "date": date or "", "view": a.view, "camera": a.camera, "width": s["header"].get("width", ""),
                "csv_path": str(path.relative_to(L.TEST_VIDEOS)).replace("\\", "/"),
                "label_file": str(label_file.relative_to(L.REPO)).replace("\\", "/"),
                "score_offset": a.score_offset, "video_offset": a.video_offset, "own_makes": a.own_makes,
                "own_attempts": a.own_attempts, "notes": a.notes})
    L.write_registry(reg)
    real = [t for t in truths if t != "NOT_A_SHOT"]
    print("labels: %s  (%d shots: %d make, %d miss, %d not a shot)" % (label_file.name, n, real.count("MAKE"), real.count("MISS"), truths.count("NOT_A_SHOT")))
    print("registry: %s now has %d sessions" % (L.REGISTRY.name, len(reg)))
    if s["header"].get("camera") != a.camera:
        print("note: the recording's own camera tag is '%s'; the replay will use '%s' (as given)" % (s["header"].get("camera"), a.camera))


if __name__ == "__main__":
    main()
