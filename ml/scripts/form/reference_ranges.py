"""Typical free-throw form, as a side-on camera would see it.

Data: "Free Throw Open Data" by lblommesteyn, CC BY 4.0, https://github.com/lblommesteyn/freethrow-open-data
(3D joints estimated from 2026 NBA Playoffs broadcasts; not affiliated with the NBA). The data stays outside this repository.

Run:  python -I reference_ranges.py <data folder of the clone> <output .json>
Only the side view (distance to the basket, height) is used, because that is all the phone will see.
Lengths are divided by the torso length, so height of the player and size in the picture do not matter.
"""
import csv, glob, hashlib, json, math, os, statistics, sys

HELD_OUT_SHARE = 0.25
# The measures the coach may warn about. Left out: follow-through (cut off by the end of 30 % of clips, and least alike on
# unseen shooters: 59 % inside), dip-to-release time (71 %) and elbow angle at the set point (very wide range).
USED = ("knee_bend_deg", "elbow_release_deg", "release_height_torsos", "trunk_lean_deg")


def side(p):                      # [x, y, z] -> (towards the shooter from the basket, up)
    return (p[1], p[2])


def angle(a, b, c):               # angle at b, degrees
    v, w = (a[0] - b[0], a[1] - b[1]), (c[0] - b[0], c[1] - b[1])
    n = math.hypot(*v) * math.hypot(*w)
    return math.degrees(math.acos(max(-1, min(1, (v[0] * w[0] + v[1] * w[1]) / n)))) if n else None


def frames(shot):
    """(time, joints) with the stray points the dataset's notes warn about removed."""
    hips = [f["data"][j] for f in shot["tracking"] for j in ("L_HIP", "R_HIP") if j in f["data"]]
    mid = [statistics.median(h[i] for h in hips) for i in range(3)]
    for f in shot["tracking"]:
        yield f["time"], {n: p for n, p in f["data"].items() if math.dist(p, mid) <= 5 and -1 <= p[2] <= 10.5}


def measure(shot):
    fr = list(frames(shot))
    after = [j for t, j in fr if 0 <= t <= 0.3 and "L_WRIST" in j and "R_WRIST" in j]
    if not after:
        return None
    hand = max("LR", key=lambda s: statistics.mean(j[s + "_WRIST"][2] for j in after))   # the higher hand after release
    names = [hand + "_" + n for n in ("SHOULDER", "ELBOW", "WRIST", "HIP", "KNEE", "ANKLE")]
    body = [(t, [side(j[n]) for n in names]) for t, j in fr if all(n in j for n in names)]
    before = [(t, b) for t, b in body if -1.5 <= t <= 0]
    release = min(body, key=lambda tb: abs(tb[0]), default=None)
    if len(before) < 15 or release is None or abs(release[0]) > 0.1:
        return None
    sh, el, wr, hip, knee, ankle = release[1]
    torso = statistics.median(math.dist(b[0], b[3]) for _, b in body)
    dip_t, dip = min(((t, angle(b[3], b[4], b[5])) for t, b in before), key=lambda x: x[1])
    held = 0.0
    for t, b in body:                                  # follow-through: the wrist stays above the shoulder
        if t < 0:
            continue
        if b[2][1] < b[0][1]:
            break
        held = t
    return {
        "knee_bend_deg": 180 - dip,
        "elbow_set_deg": min(angle(b[0], b[1], b[2]) for t, b in before if t >= -0.6),
        "elbow_release_deg": angle(sh, el, wr),
        "release_height_torsos": (wr[1] - sh[1]) / torso,      # wrist above the shoulder
        "trunk_lean_deg": math.degrees(math.atan2(hip[0] - sh[0], sh[1] - hip[1])),   # + = leaning to the basket
        "dip_to_release_s": -dip_t,
        "follow_through_s": held,
        "_censored": held >= body[-1][0] - 0.05,       # still up when the clip ends
    }


def percentile(values, p):
    v = sorted(values)
    k = (len(v) - 1) * p
    lo = int(k)
    return v[lo] + (v[min(lo + 1, len(v) - 1)] - v[lo]) * (k - lo)


def held_out(player):             # by shooter, and the same every run
    return hashlib.md5(player.encode()).digest()[0] < 256 * HELD_OUT_SHARE


def main(data, out):
    made = {r["shot_id"]: r["made"] == "1" for r in csv.DictReader(open(os.path.join(data, "free_throws.csv"), encoding="utf-8"))}
    shots, skipped = [], 0
    for path in sorted(glob.glob(os.path.join(data, "pose", "*.json"))):
        shot = json.load(open(path, encoding="utf-8"))
        m = measure(shot)
        if m is None:
            skipped += 1
            continue
        shots.append((shot["player"], made[shot["shot_id"]], m))
    names = [k for k in shots[0][2] if not k.startswith("_")]
    train = [s for s in shots if not held_out(s[0])]
    test = [s for s in shots if held_out(s[0])]
    ranges = {}
    print(f"{len(shots)} shots measured, {skipped} skipped; learning from {len(set(s[0] for s in train))} shooters "
          f"({len(train)} shots), checking on {len(set(s[0] for s in test))} others ({len(test)} shots)")
    print(f"{'measure':24}{'low':>8}{'middle':>8}{'high':>8}{'held-out inside':>18}{'makes':>8}{'misses':>8}")
    for k in names:
        per_player = {}                       # one value per shooter, so frequent shooters do not dominate
        for player, _, m in train:
            per_player.setdefault(player, []).append(m[k])
        v = [statistics.median(x) for x in per_player.values()]
        lo, mid, hi = (percentile(v, p) for p in (0.05, 0.5, 0.95))
        inside = sum(lo <= m[k] <= hi for _, _, m in test) / len(test)
        a = statistics.median(m[k] for _, ok, m in shots if ok)
        b = statistics.median(m[k] for _, ok, m in shots if not ok)
        ranges[k] = {"low": round(lo, 2), "middle": round(mid, 2), "high": round(hi, 2), "use": k in USED}
        print(f"{k:24}{lo:8.2f}{mid:8.2f}{hi:8.2f}{inside:17.0%}{a:8.2f}{b:8.2f}")
    for label, keys in (("all measures", names), ("used measures", USED)):
        outside = [sum(not ranges[k]["low"] <= m[k] <= ranges[k]["high"] for k in keys) for _, _, m in test]
        print(f"held-out shots, {label}: no warning {sum(n == 0 for n in outside) / len(test):.0%}, "
              f"at most one {sum(n <= 1 for n in outside) / len(test):.0%}")
    print("follow-through still held at the end of the clip:", f"{sum(m['_censored'] for _, _, m in shots) / len(shots):.0%}")
    json.dump({"source": "Free Throw Open Data by lblommesteyn, CC BY 4.0, https://github.com/lblommesteyn/freethrow-open-data",
               "note": "5th to 95th percentile of per-shooter medians, side view; typical, not 'correct'",
               "shooters": len(set(s[0] for s in train)), "ranges": ranges}, open(out, "w"), indent=1)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
