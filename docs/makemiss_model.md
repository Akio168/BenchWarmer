# Trained make/miss model (first version, 2026-12-05)

A small tree model that estimates the probability that a shot was a make. **It runs in the background only:
the app still shows the rules' verdict.** The probability is saved in the recording (`#shot ...,model=0.93`)
so we can compare it with the truth on real sessions before it is allowed to decide anything.

## How it works
1. The RULES (`ShotDetector`) still find the attempt and produce a verdict.
2. `ShotSession` keeps the last 8 s of ball positions. When a shot finishes, `ShotFeatures.compute` turns the
   attempt's ball track + the rim box + the rules' verdict into 46 numbers, all RELATIVE TO THE RIM (positions in
   rim widths, speeds in rim widths per second): where the ball crossed the ring line, the last place it was
   seen above the rim, the first place below it, how long it was unseen, bounces near the rim, how many frames
   were seen inside the rim box, the rules' verdict and reason, the camera placement, ... 
3. `MakeMissModel` (60 small decision trees, plain Java, numbers in the generated `MakeMissModelData.java`)
   adds up the trees' answers and returns P(make).
The same Java class computes the features when training data is exported and in the app, so they can't drift apart.

## How it was trained
```
gradlew testDebugUnitTest --tests *FeatureExportTest -Dsim.features=<repo>/ml/data/features.csv -Dsim.sessions=60 -Dsim.shots=60
python ml/scripts/train_makemiss.py ml/data/features.csv --out android/app/src/main/java/com/benchwarmer/shots/MakeMissModelData.java
```
Training data: SIMULATED sessions (see `docs/simulator.md`): 3 placements x 60 sessions x 60 shots, 10,107 shots
the app noticed, each matched to its true result. Every session has a RANDOMISED detector quality and shooter
skill. Needs pandas, numpy and scikit-learn (`pip install scikit-learn`); a few seconds on a laptop.
`MakeMissModelTest` proves the Java model gives exactly the numbers scikit-learn gave (golden examples).

## Results - ALL ON SIMULATED DATA
| test | rules right | model right |
|---|---|---|
| 5-fold CV by session (never saw the session) | 89.5 % | 96.6 % |
| trained without `behind`, tested on `behind` | 92.6 % | 97.7 % |
| trained without `sideline`, tested on `sideline` | 86.9 % | 94.3 % |
| trained without `center`, tested on `center` | 89.0 % | 96.5 % |
| fresh sessions in Java (default noise): behind / sideline / center | 90.1 / 88.6 / 88.9 % | 96.0 / 96.5 / 95.5 % |

Real test videos (counts only): the model's make/miss counts equal the truth on all four labelled videos
(30/0, 1/1, 3/2, 2/2) – the same as the rules. That is 38 shots, the rules were tuned on them, and counts can
agree by luck, so it is weak evidence; it only shows the model doesn't break them.

## What these numbers do NOT mean
* The simulator produced both the training data and the test data, so the model has learned the simulator's
  physics and noise. The gap to real courts is unknown. Held-out PLACEMENTS and randomised noise reduce, not remove, the risk.
* Most of the model's signal is the rules' own verdict (`rules_made` has about two thirds of the importance)
  plus corrections from timing and rim-bounce features: it is a "second opinion that knows when the rules err".
* It judges only shots the rules noticed. Missed attempts and false attempts are the tracker's problem
  (see the candidate fixes in `docs/simulator.md`).
* "Combined" (use the model only when it is sure) did NOT beat the model alone in simulation (94.7 % vs 96.6 %).

## When may the model take over?
Not before a REAL session shows it is better. Criteria: sessions recorded with the new app, every wrong verdict
fixed with "Fix last", at least ~150 shots per placement, model right more often than the rules on
whole sessions it was not trained on, per placement. Compare with `SessionEvaluator.rows` (rules vs `modelP`).
Then retrain with real shots added (the same script; real rows need the same columns).

## Files
`shots/ShotFeatures`, `shots/MakeMissModel`, `shots/MakeMissModelData` (generated), `ShotSession.withModelOpinion`,
`ml/scripts/train_makemiss.py`, tests `ShotFeaturesTest`, `MakeMissModelTest`, `FeatureExportTest`, `MakeMissEvalReportTest`.
