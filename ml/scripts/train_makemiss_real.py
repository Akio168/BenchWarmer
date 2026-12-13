"""Train / judge the make/miss model on REAL labelled shots (every session in docs/sessions_registry.csv).

Inputs (both written by Java tests, git-ignored):
  ml/data/features_real.csv  RealFeatureExportTest: session,view,day,truth,sim_p,app_made + the ShotFeatures columns (one row per real labelled shot)
  ml/data/features.csv       FeatureExportTest: simulated shots (same feature columns), used for the "sim + real" variant

Judging rule: ONLY on whole held-out sessions / days (never a random split; shots of one session leak into each other).

PRE-DECLARED BEFORE ANY RESULT WAS LOOKED AT (2026-12-14, 325 real shots, 8 registered sessions):
  settings (all with subsample 0.8):  A = 60 trees, depth 3, lr 0.1   (the setting of the earlier runs)
                                      B = 100 trees, depth 2, lr 0.1
                                      C = 100 trees, depth 4, lr 0.05
  variants:  real      trained on the real shots of the OTHER sessions only
             simreal   all simulated shots + real shots of the other sessions, real weighted 5x
  seeds:     3 (0,1,2); accuracies are the mean over the seeds, probabilities the mean over the seeds
  decision rule for the model that is deployed as the SHADOW model:
             the (setting, variant) with the highest MEAN of the two views' leave-one-session-out accuracies (side and centre weigh the same);
             ties (within 0.25 point) go to the simpler one: smaller depth, then fewer trees, then "real" before "simreal".
  The deployed model is then trained on ALL real shots (plus the simulated ones for simreal). Nothing else is chosen on the held-out numbers.

Columns of the report: rules = the replay's rules verdict, app = the live verdict at the time of the export (rules + sim-model overrule + guard +
rim-rattle + throw check), sim = the sim-trained model alone, then every (setting, variant) model alone.
"composite" = the live decision (rules, sideline model overrule with the ring guard, rim-rattle rule) but with THIS model's probability in place of the sim model's.

  python -I ml/scripts/train_makemiss_real.py [--out android/app/src/main/java/com/benchwarmer/shots/MakeMissModelRealData.java]
"""
import argparse
import sys
from pathlib import Path

import numpy as np
import pandas as pd
from joblib import Parallel, delayed
from sklearn.ensemble import GradientBoostingClassifier

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from train_makemiss import export_java  # noqa: E402  (reuse the Java writer)

REAL_WEIGHT = 5.0
SEEDS = (0, 1, 2)
SETTINGS = {"A": dict(n_estimators=60, max_depth=3, learning_rate=0.1),
            "B": dict(n_estimators=100, max_depth=2, learning_rate=0.1),
            "C": dict(n_estimators=100, max_depth=4, learning_rate=0.05)}
VARIANTS = ("real", "simreal")
META_REAL = ["session", "view", "day", "truth", "sim_p", "app_made"]
META_SIM = ["session", "placement", "kind", "distance", "matched", "label"]
MODEL_MAKE_MAX_RADIAL = 2.5      # ShotConfig.modelMakeMaxRadial
RIM_RATTLE_BOUNCES = 2           # ShotConfig.rimRattleBounces


def model(setting, seed):
    return GradientBoostingClassifier(subsample=0.8, random_state=seed, **SETTINGS[setting])


def fit(setting, variant, seed, Xs, ys, X, y):
    if variant == "real":
        return model(setting, seed).fit(X, y)
    return model(setting, seed).fit(np.vstack([Xs, X]), np.concatenate([ys, y]),
                                    sample_weight=np.concatenate([np.ones(len(ys)), np.full(len(y), REAL_WEIGHT)]))


def group_of(row):
    # one "session" per recording; the three tiny 12-05 centre files are merged (17 shots) so no fold is nearly empty
    if row.view == "centre" and row.day == "1205" and row.session != "session_20261205_174623":
        return "centre_1205_small"
    return row.session


def composite(real, p):
    """The live decision with probability p in place of the sim model's (see ShotSession.modelRule / rattleRule)."""
    rules = real["rules_made"].to_numpy(int)
    out = rules.copy()
    side = (real.view == "side").to_numpy()
    mrad = real["min_radial"].to_numpy(float)
    nb = real["n_bounces"].to_numpy(float)
    says = (p >= 0.5).astype(int)
    for i in range(len(out)):
        if not side[i]:
            continue
        if says[i] != out[i] and not (says[i] == 1 and not (mrad[i] <= MODEL_MAKE_MAX_RADIAL)):
            out[i] = says[i]
        if out[i] == 1 and nb[i] >= RIM_RATTLE_BOUNCES:
            out[i] = 0
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--real", default=str(HERE.parent / "data" / "features_real.csv"))
    ap.add_argument("--sim", default=str(HERE.parent / "data" / "features.csv"))
    ap.add_argument("--out", default=None, help="write the chosen model as Java (class MakeMissModelRealData)")
    args = ap.parse_args()

    real = pd.read_csv(args.real, dtype={"day": str})
    feats = [c for c in real.columns if c not in META_REAL]
    sim = pd.read_csv(args.sim)
    sim = sim[sim.matched == 1].reset_index(drop=True)
    assert [c for c in sim.columns if c not in META_SIM] == feats, "feature columns of the two tables differ"
    Xs, ys = sim[feats].to_numpy(float), sim["label"].to_numpy(int)
    real["group"] = [group_of(r) for r in real.itertuples()]
    X, y = real[feats].to_numpy(float), real["truth"].to_numpy(int)
    rules = real["rules_made"].to_numpy(int)
    app = real["app_made"].to_numpy(int)
    sim_p = real["sim_p"].to_numpy(float)
    side, centre = (real.view == "side").to_numpy(), (real.view == "centre").to_numpy()
    print(f"real shots: {len(real)} ({', '.join(f'{v} {n}' for v, n in real.view.value_counts().items())}); makes {y.mean() * 100:.0f}%")
    print(real.groupby(["view", "day"]).size().to_string(), "\n")

    # --- folds: (name, train mask, test mask) ---
    folds = []
    for g in sorted(set(real.group)):
        te = (real.group == g).to_numpy()
        folds.append(("loso", g, ~te, te))
    for v in ("side", "centre"):
        for d in sorted(set(real.day[real.view == v])):
            te = ((real.view == v) & (real.day == d)).to_numpy()
            tr = ((real.view == v) & (real.day != d)).to_numpy()
            folds.append(("day", f"{v}_{d}", tr, te))

    def job(kind, name, tr, te, setting, variant, seed):
        p = fit(setting, variant, seed, Xs, ys, X[tr], y[tr]).predict_proba(X[te])[:, 1]
        return kind, name, setting, variant, seed, p

    jobs = [(k, n, tr, te, s, v, sd) for (k, n, tr, te) in folds for s in SETTINGS for v in VARIANTS for sd in SEEDS]
    print(f"{len(jobs)} fits ...", flush=True)
    results = Parallel(n_jobs=-1)(delayed(job)(*j) for j in jobs)
    # pred[kind][(setting, variant)] = list over seeds of arrays (nan where the shot is not in a test fold)
    pred = {}
    for kind, name, setting, variant, seed, p in results:
        te = next(t for (k, n, tr, t) in folds if k == kind and n == name)
        arr = pred.setdefault(kind, {}).setdefault((setting, variant, seed), np.full(len(y), np.nan))
        arr[te] = p

    def acc_of(mask, verdict):
        return int(((verdict[mask] == y[mask])).sum())

    def mean_acc(kind, key, mask):
        r = []
        for sd in SEEDS:
            p = pred[kind][key + (sd,)]
            r.append(int(((p[mask] > 0.5).astype(int) == y[mask]).sum()))
        return float(np.mean(r))

    def avgp(kind, key):
        return np.mean([pred[kind][key + (sd,)] for sd in SEEDS], axis=0)

    def cell(n_right, n):
        return f"{n_right:6.1f}/{n:<3d} {100 * n_right / n:5.1f}%"

    # --- main table: leave-one-session-out ---
    keys = [(s, v) for s in SETTINGS for v in VARIANTS]
    print("=== LEAVE-ONE-SESSION-OUT (train on the other sessions of both views); model alone, mean over 3 seeds ===")
    head = f"{'held-out':<26}{'n':>4} {'rules':>12} {'app':>12} {'sim':>12} " + " ".join(f"{s}-{v:<7}" .rjust(12) for s, v in keys)
    print(head)
    rows = [(g, (real.group == g).to_numpy()) for g in sorted(set(real.group))] + [("ALL side", side), ("ALL centre", centre), ("ALL", np.ones(len(y), bool))]
    for name, m in rows:
        n = int(m.sum())
        line = f"{name:<26}{n:>4} {acc_of(m, rules):>5}/{n:<3d}{100 * acc_of(m, rules) / n:5.1f}% {acc_of(m, app):>5}/{n:<3d}{100 * acc_of(m, app) / n:5.1f}% {acc_of(m, (sim_p > 0.5).astype(int)):>5}/{n:<3d}{100 * acc_of(m, (sim_p > 0.5).astype(int)) / n:5.1f}% "
        line += " ".join(f"{mean_acc('loso', k, m):6.1f} {100 * mean_acc('loso', k, m) / n:5.1f}%" for k in keys)
        print(line)
    print()

    # --- decision rule ---
    score = {}
    for k in keys:
        a_s, a_c = mean_acc("loso", k, side) / side.sum(), mean_acc("loso", k, centre) / centre.sum()
        score[k] = (a_s + a_c) / 2
    best = max(score.values())
    cands = [k for k in keys if score[k] >= best - 0.0025]
    cands.sort(key=lambda k: (SETTINGS[k[0]]["max_depth"], SETTINGS[k[0]]["n_estimators"], VARIANTS.index(k[1])))
    chosen = cands[0]
    print("mean of the two views' LOSO accuracy per (setting, variant):")
    for k in keys:
        print(f"   {k[0]}-{k[1]:<8} side {100 * mean_acc('loso', k, side) / side.sum():5.1f}%  centre {100 * mean_acc('loso', k, centre) / centre.sum():5.1f}%  mean {100 * score[k]:5.2f}%")
    spread = [score[k] for k in keys]
    print(f"spread of the mean over the 6 models: {100 * min(spread):.2f}% .. {100 * max(spread):.2f}%")
    print(f"CHOSEN by the pre-declared rule: setting {chosen[0]} {SETTINGS[chosen[0]]}, variant {chosen[1]}  (candidates within 0.25 point: {cands})\n")

    # --- day split ---
    print("=== TRAIN ON THE OTHER DAYS, TEST ON ONE DAY (same view only); model alone, mean over 3 seeds ===")
    print(head.replace("held-out", "held-out day"))
    for v, m_v in (("side", side), ("centre", centre)):
        for d in sorted(set(real.day[real.view == v])):
            m = m_v & (real.day == d).to_numpy()
            n = int(m.sum())
            line = f"{v}_{d:<21}{n:>4} {acc_of(m, rules):>5}/{n:<3d}{100 * acc_of(m, rules) / n:5.1f}% {acc_of(m, app):>5}/{n:<3d}{100 * acc_of(m, app) / n:5.1f}% {acc_of(m, (sim_p > 0.5).astype(int)):>5}/{n:<3d}{100 * acc_of(m, (sim_p > 0.5).astype(int)) / n:5.1f}% "
            line += " ".join(f"{mean_acc('day', k, m):6.1f} {100 * mean_acc('day', k, m) / n:5.1f}%" for k in keys)
            print(line)
        n = int(m_v.sum())
        line = f"ALL {v:<22}{n:>4} {acc_of(m_v, rules):>5}/{n:<3d}{100 * acc_of(m_v, rules) / n:5.1f}% {acc_of(m_v, app):>5}/{n:<3d}{100 * acc_of(m_v, app) / n:5.1f}% {acc_of(m_v, (sim_p > 0.5).astype(int)):>5}/{n:<3d}{100 * acc_of(m_v, (sim_p > 0.5).astype(int)) / n:5.1f}% "
        line += " ".join(f"{mean_acc('day', k, m_v):6.1f} {100 * mean_acc('day', k, m_v) / n:5.1f}%" for k in keys)
        print(line)
    print()

    # --- composite on the side (live decision with the chosen model's probability) ---
    print("=== SIDE: the live decision (rules + model overrule with the ring guard + rim-rattle) with each model's LOSO probability ===")
    n = int(side.sum())
    print(f"   rules alone {acc_of(side, rules)}/{n}   live app (sim model) {acc_of(side, app)}/{n}   rules + rattle only {acc_of(side, np.where((rules == 1) & (real['n_bounces'].to_numpy(float) >= RIM_RATTLE_BOUNCES), 0, rules))}/{n}")
    for k in keys:
        # composite with the seed-averaged probability
        pk = avgp("loso", k)
        print(f"   composite with {k[0]}-{k[1]:<8} {acc_of(side, composite(real, pk))}/{n}   model alone {acc_of(side, (pk > 0.5).astype(int))}/{n}")
    print()

    # --- calibration of the chosen model (LOSO probabilities, all views) ---
    pc = avgp("loso", chosen)
    print(f"=== CALIBRATION of {chosen[0]}-{chosen[1]} (leave-one-session-out probabilities, seed mean) ===")
    print(f"{'p bin':<12}{'n':>5}{'mean p':>9}{'real make rate':>16}")
    bins = [0, 0.1, 0.3, 0.5, 0.7, 0.9, 1.0001]
    for lo, hi in zip(bins[:-1], bins[1:]):
        m = (pc >= lo) & (pc < hi)
        if m.sum():
            print(f"[{lo:.1f},{min(hi, 1):.1f}){'':<3}{int(m.sum()):>5}{pc[m].mean():>9.2f}{y[m].mean():>16.2f}")
    print()

    if args.out:
        s, v = chosen
        Xtrain = X
        clf = fit(s, v, 0, Xs, ys, X, y)
        info = (f"{len(real)} REAL labelled shots (8 sessions, 2026-12-05..13)"
                + (f" + {len(ys)} simulated (real weight {REAL_WEIGHT:g})" if v == "simreal" else "")
                + f", {SETTINGS[s]['n_estimators']} trees depth {SETTINGS[s]['max_depth']} lr {SETTINGS[s]['learning_rate']}; SHADOW only")
        export_java(clf, feats, Xtrain, args.out, info, class_name="MakeMissModelRealData", script="train_makemiss_real.py")


if __name__ == "__main__":
    sys.exit(main())
