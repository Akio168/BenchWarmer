"""Train / judge the make/miss model on REAL labelled shots (2026-12-05 and 2026-12-07 sessions).

Inputs (both written by Java tests, git-ignored):
  ml/data/features_real.csv  RealFeatureExportTest: session,view,day,truth,sim_p + the ShotFeatures columns (one row per real labelled shot)
  ml/data/features.csv       FeatureExportTest: simulated shots (same feature columns), used for the "sim + real" model

Judging rule: ONLY on whole held-out sessions (never a random split; shots of one session leak into each other).
Models (fixed hyper-parameters, chosen before looking at any result - 60 trees, depth 3, lr 0.1, subsample 0.8):
  rules     the app's current rules (rules_made column of the replay, default settings)
  sim       the sim-trained model that is in the app now (sim_p column = what MakeMissModel gave in the replay)
  real      gradient-boosted trees trained on real shots of the OTHER sessions
  sim+real  trained on all simulated shots + real shots of the other sessions (real weighted REAL_WEIGHT x)

  python ml/scripts/train_makemiss_real.py [--out android/app/src/main/java/com/benchwarmer/shots/MakeMissModelData.java --which real|simreal]
"""
import argparse
import sys
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.ensemble import GradientBoostingClassifier

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from train_makemiss import export_java  # noqa: E402  (reuse the Java writer)

REAL_WEIGHT = 5.0
META_REAL = ["session", "view", "day", "truth", "sim_p"]
META_SIM = ["session", "placement", "kind", "distance", "matched", "label"]


def model(seed=0):
    return GradientBoostingClassifier(n_estimators=60, max_depth=3, learning_rate=0.1, subsample=0.8, random_state=seed)


def fit_real(X, y):
    return model().fit(X, y)


def fit_simreal(Xs, ys, X, y):
    return model().fit(np.vstack([Xs, X]), np.concatenate([ys, y]),
                       sample_weight=np.concatenate([np.ones(len(ys)), np.full(len(y), REAL_WEIGHT)]))


def group_of(row):
    # one "session" per recording; the three tiny 12-05 centre files are merged (14 shots) so no fold is nearly empty
    if row.view == "centre" and row.day == "1205" and row.session != "session_20261205_174623":
        return "centre_1205_small"
    return row.session


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--real", default=str(HERE.parent / "data" / "features_real.csv"))
    ap.add_argument("--sim", default=str(HERE.parent / "data" / "features.csv"))
    ap.add_argument("--out", default=None)
    ap.add_argument("--which", default="simreal", choices=["real", "simreal"])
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
    sim_p = real["sim_p"].to_numpy(float)
    print(f"real shots: {len(real)} ({', '.join(f'{v} {n}' for v, n in real.view.value_counts().items())}); makes {y.mean() * 100:.0f}%")
    print(real.groupby(["view", "day"]).size().to_string(), "\n")

    # predictions of each model for every real shot, always made by a model that never saw the shot's group
    pred = {k: np.full(len(y), np.nan) for k in ("real_loso", "simreal_loso", "real_day", "simreal_day")}
    for g in sorted(set(real.group)):
        te = (real.group == g).to_numpy()
        tr = ~te
        pred["real_loso"][te] = fit_real(X[tr], y[tr]).predict_proba(X[te])[:, 1]
        pred["simreal_loso"][te] = fit_simreal(Xs, ys, X[tr], y[tr]).predict_proba(X[te])[:, 1]
    # day split inside each view: train on one day, test on the other (both directions)
    for v in ("side", "centre"):
        for test_day in ("1205", "1207"):
            te = ((real.view == v) & (real.day == test_day)).to_numpy()
            tr = ((real.view == v) & (real.day != test_day)).to_numpy()
            pred["real_day"][te] = fit_real(X[tr], y[tr]).predict_proba(X[te])[:, 1]
            pred["simreal_day"][te] = fit_simreal(Xs, ys, X[tr], y[tr]).predict_proba(X[te])[:, 1]

    def acc(mask, p):
        ok = ((p[mask] > 0.5).astype(int) == y[mask])
        return f"{ok.sum():3d}/{mask.sum():<3d} {100 * ok.mean():5.1f}%"

    def table(title, masks, real_key, simreal_key):
        print(f"--- {title} ---")
        print(f"{'held-out':<34} {'rules':>13} {'sim model':>13} {'real':>13} {'sim+real':>13}")
        for name, m in masks:
            m = m.to_numpy() if hasattr(m, "to_numpy") else m
            print(f"{name:<34} {acc(m, rules.astype(float)):>13} {acc(m, sim_p):>13} "
                  f"{acc(m, pred[real_key]):>13} {acc(m, pred[simreal_key]):>13}")
        print()

    side, centre = (real.view == "side"), (real.view == "centre")
    table("leave-one-session-out (train on the other real sessions of BOTH views)",
          [(f"{g}  ({(real.group == g).sum()} shots)", real.group == g) for g in sorted(set(real.group))]
          + [("ALL side", side), ("ALL centre", centre), ("ALL", real.view.notna())], "real_loso", "simreal_loso")
    table("train on one day, test on the other day, same view",
          [("side, test 12-05 (train 12-07)", side & (real.day == "1205")), ("side, test 12-07 (train 12-05)", side & (real.day == "1207")),
           ("centre, test 12-05 (train 12-07)", centre & (real.day == "1205")), ("centre, test 12-07 (train 12-05)", centre & (real.day == "1207")),
           ("ALL side", side), ("ALL centre", centre)], "real_day", "simreal_day")

    if args.out:
        which = "real" if args.which == "real" else "simreal"
        clf = fit_real(X, y) if which == "real" else fit_simreal(Xs, ys, X, y)
        info = (f"{len(real)} REAL labelled shots (sessions 2026-12-05 and 2026-12-07)"
                + (f" + {len(ys)} simulated (real weight {REAL_WEIGHT:g})" if which == "simreal" else "") + ", 60 trees depth 3; SHADOW only")
        export_java(clf, feats, X, args.out, info)


if __name__ == "__main__":
    sys.exit(main())
