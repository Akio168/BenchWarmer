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

## 2026-12-08: first test on REAL labelled shots (decision: keep the sim-trained shadow model)
Data: 265 real labelled shots (MAKE/MISS only), replayed with today's default rules (`minTrackHits` 2, centre rule off) and an explicit
camera placement (the recordings' camera tags are unreliable: the 12-05 side file says `center`, the 12-07 side file says `behind`):
side 125 (12-05: 59, 12-07: 66), centre 140 (12-05: 90, 12-07: 50); 50 % makes. Table `ml/data/features_real.csv` from
`RealFeatureExportTest` (git-ignored), trained and judged by `ml/scripts/train_makemiss_real.py`. Models: 60 trees, depth 3, lr 0.1
(fixed beforehand, nothing tuned on the held-out data); "sim+real" = all simulated shots + the real shots of the other sessions, real weighted 5x.
Every number below comes from a model that never saw the shot's session (n right / n).

Train on one day, test on the other day of the same view:

| held-out | rules | sim model (in the app) | real only | sim + real |
|---|---|---|---|---|
| side, test 12-05 (train 12-07) | 52/59 | 55/59 | 44/59 | 57/59 |
| side, test 12-07 (train 12-05) | 55/66 | 57/66 | 56/66 | 57/66 |
| **all side** | 107/125 (85.6 %) | 112/125 (89.6 %) | 100/125 (80.0 %) | 114/125 (91.2 %) |
| centre, test 12-05 (train 12-07) | 64/90 | 57/90 | 44/90 | 54/90 |
| centre, test 12-07 (train 12-05) | 44/50 | 44/50 | 22/50 | 43/50 |
| **all centre** | 108/140 (77.1 %) | 101/140 (72.1 %) | 66/140 (47.1 %) | 97/140 (69.3 %) |

Leave-one-session-out (train on the other real sessions of both views): all side 107 / 112 / 99 / 112 and all centre 108 / 101 / 99 / 105
(rules / sim / real / sim+real) of 125 and 140; overall 215 / 213 / 198 / 217 of 265.

What this says:
* A model trained on real shots ONLY is worse than the rules (centre 12-07 from 12-05: 22/50, i.e. below chance): 125-140 shots from two days are too few for 46 features, and the two days differ (rim position, crop pass, lighting).
* Sim + real is about the same as the sim model: +2 shots at the side (114 vs 112 of 125), −4 at the centre (97 vs 101 of 140). Differences of 2-4 shots are noise at this size.
* The sim model beats the rules at the side (112 vs 107) but not at the centre (101 vs 108). **No model beats the rules AND the sim model in BOTH views, so nothing is replaced**: the sim-trained model stays the shadow model, the rules stay the live verdict, `MakeMissModelData.java` is unchanged.
* The centre numbers for the rules are with the centre rule OFF (today's default); with it on they were 36/50 on 12-07.
* Not verified: why the real-only model fails across days (not investigated); more data per placement and a second day at the same set-up are the cheap way to find out.
* Side effect found while exporting: with `minTrackHits` = 2 the replay of the 12-05 centre session keeps only 90 of 102 real shots (12 real shots never counted; the ball is tiny at half court and often seen in a single frame above the rim), against 2 false attempts removed there; on the 12-07 side session it removes 7 false attempts for 1 real shot. See `RealLabelsReportTest`. Suggested: apply `minTrackHits` 2 only when the camera is not `center` (not changed here).

## 2026-12-14: retrained on ALL 325 real shots, deployed as a SHADOW model (the live verdict is unchanged)
Data: 325 real MAKE/MISS shots from 8 registered sessions (`docs/sessions_registry.csv`): side 174 (12-05: 57, 12-07: 66, 12-13: 51), centre 151 (12-05: 101, 12-07: 50); 52 % makes.
Table `ml/data/features_real.csv` (`RealFeatureExportTest`, now with the live verdict `app_made`), judged by `ml/scripts/train_makemiss_real.py`.
**Everything below was declared before any result was looked at** (it is also the docstring of the script):

* settings (all subsample 0.8): **A** 60 trees depth 3 lr 0.1 (the earlier setting), **B** 100 trees depth 2 lr 0.1, **C** 100 trees depth 4 lr 0.05; variants **real** (real shots of the other sessions only) and **simreal** (+ 10,107 simulated shots, real weighted 5x); 3 seeds, accuracies are the mean over the seeds.
* judging: leave-one-session-out (train on the other sessions of both views; the three tiny 12-05 centre files are merged into one fold of 17 shots) and train-on-the-other-days-test-one-day (same view).
* **decision rule for the deployed shadow model:** the (setting, variant) with the highest mean of the two views' leave-one-session-out accuracy (side and centre weigh the same); ties within 0.25 point go to the simpler one (smaller depth, fewer trees, "real" before "simreal").

### Leave-one-session-out, model alone (n right / n, mean of 3 seeds)
| held-out | n | rules | live app | sim model | A real | A sim+real | B real | B sim+real | C real | **C sim+real** |
|---|---|---|---|---|---|---|---|---|---|---|
| **ALL side** | 174 | 148 (85.1 %) | 162 (93.1 %) | 156 (89.7 %) | 155.0 (89.1 %) | 158.7 (91.2 %) | 153.0 (87.9 %) | 160.0 (92.0 %) | 156.0 (89.7 %) | **158.0 (90.8 %)** |
| **ALL centre** | 151 | 111 (73.5 %) | 111 (73.5 %) | 105 (69.5 %) | 113.0 (74.8 %) | 112.3 (74.4 %) | 113.0 (74.8 %) | 112.3 (74.4 %) | 114.0 (75.5 %) | **116.3 (77.0 %)** |
| mean of the two views | | 79.3 % | 83.3 % | 79.6 % | 81.96 % | 82.79 % | 81.38 % | 83.17 % | 82.58 % | **83.92 %** |

Spread of the mean over the 6 models: 81.4 % .. 83.9 % (2.5 points; the ordering inside it is noise-sized). **Chosen by the rule: C, sim+real** (best mean 83.92 %, no tie).
Per session (side: 12-05 53.3/57, 12-07 58.3/66, 12-13 46.3/51; centre: 12-05 big 63.3/84, 12-07 44.0/50, small 12-05 files 9.0/17).

### Train on the other days, test one day (same view; model alone)
| held-out day | n | rules | live app | sim model | A real | A sim+real | B real | B sim+real | C real | C sim+real |
|---|---|---|---|---|---|---|---|---|---|---|
| ALL side | 174 | 148 | 162 | 156 | 156.3 | 158.7 | 162.7 | 159.7 | 153.7 | 161.0 (92.5 %) |
| ALL centre | 151 | 111 | 111 | 105 | 72.3 | 101.0 | 72.7 | 99.3 | 78.7 | 104.3 (69.1 %) |

This harsher split (centre has only two days, so one day is the whole training set) shows what the leave-one-session-out table hides: **at the centre every real-only model collapses to chance (48-52 %) and sim+real stays below the rules (104.3 vs 111)**; at the side the chosen model is 161/174.

### The live decision with each model's probability (side only; rules + model overrule with the ring guard + rim-rattle)
rules alone 148/174, rules + rattle only 157/174, **live app (sim model) 162/174**; with the C sim+real probability 163/174, B sim+real 164/174, A sim+real 163/174, the real-only ones 156-160/174. A 1-2 shot difference to the live app is not a difference.

### Calibration of the chosen model (leave-one-session-out probabilities, all 325 shots)
| p | n | mean p | real make rate |
|---|---|---|---|
| 0.0-0.1 | 96 | 0.03 | 0.03 |
| 0.1-0.3 | 21 | 0.20 | 0.29 |
| 0.3-0.5 | 19 | 0.41 | 0.32 |
| 0.5-0.7 | 23 | 0.62 | 0.65 |
| 0.7-0.9 | 66 | 0.83 | 0.70 |
| 0.9-1.0 | 100 | 0.95 | 0.93 |
Fine at the ends; the 0.7-0.9 bin is over-confident (0.83 said, 0.70 real, n = 66).

### What this means (honest reading)
* The chosen model beats the rules at both views in leave-one-session-out (side +10, centre +5 shots) and the sim-trained model too (+2 / +11), but it does **not** clearly beat the live app at the side (158 alone / 163 as the live composite vs 162), and the day split says it is worse than the rules at the centre. So: **shadow only, the verdicts, stats and UI are unchanged.**
* It was chosen by a rule fixed in advance, but the six models are within 2.5 points of each other, so the choice is not meaningful beyond "sim+real is a bit better than real-only".
* **On every session registered up to 12-13 the shadow model is IN-SAMPLE** (trained on these shots); the scoreboard column `real*` is not evidence there.
* **The true test is the next labelled session.** Wiring: `ShotSession` computes the probability (`ShotEvent.modelRealProbability`), `DetectionLog` writes it on the `#shot` line as `,model2=0.873` after the old `,model=0.948` (old files/readers unchanged), `MakeMissModelRealData.java` is the generated model (`train_makemiss_real.py --out`), the old `MakeMissModelData` is untouched.
* Compare on the next session: pull, `make_review_sheet.py`, label, `ingest_labels.py`, then `ScoreboardReportTest` - read that session's row: `real*` (shadow model alone) vs `app` vs `rules` vs `sim`, all on shots the shadow model has never seen. Adopt it only if it beats the app on that session AND the earlier held-out numbers do not contradict it (centre: it must not be worse than the rules).
