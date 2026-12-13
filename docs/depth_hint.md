# Depth hint from the ball's apparent size (2026-12-14) - result: NOT usable, nothing shipped

Idea: from one camera a ball passing in front of / behind the rim plane (front-rim misses, bounce-outs) looks like a make. A ball closer to the camera
looks bigger, so ball width / rim width might separate them. Diagnostic: `DepthDiagTest` (test source, report only) writes `ml/data/depth_diag.csv`
(325 labelled real shots of `docs/sessions_registry.csv`; sizes = `TrackPoint.size`, the tracker's smoothed box diameter, divided by the rim box width;
rim box = ring + net). Sanity check: in the rim plane the median ball/rim ratio of true makes is 0.54 (expected 0.24 m / 0.45 m = 0.53), so the
measurement itself is sound. Noise: the ball box is ~20 px at 640 px and often blurred.

## Distributions (side view, 174 real shots; median, n)
| group | feature | truth MAKE | truth MISS | AUC (miss > make) |
|---|---|---|---|---|
| rules say MAKE (88 makes / 23 misses) | ratio at ring level | 0.536 (48) | 0.540 (18) | 0.51 |
| | ratio before the ring crossing (last 0.4 s) | 0.533 (49) | 0.522 (21) | 0.41 |
| | ratio at the apex | 0.560 (88) | 0.609 (23) | 0.56 |
| | ratio below the rim | 0.547 (54) | 0.518 (22) | 0.44 |
| app says MAKE (86 makes / 7 misses) | ratio at the apex | 0.565 (86) | 0.748 (7) | 0.79 |
| | ratio over the whole flight | 0.562 (86) | 0.643 (7) | 0.70 |

Every feature: AUC 0.36-0.56 for the group that matters (rules MAKE: bounce-outs and front/back-rim misses vs real makes). The only visible effect
(the 7 fake makes left in the app's verdicts are 33 % bigger at the apex, i.e. nearer the camera, as the idea predicts) rests on 7 shots; the best single
threshold chosen on the other sessions gets 90-91 % on 93 shots, below the "always MAKE" baseline of 92 %. Centre view (151 shots): no consistent signal
(AUC flips between features, 3-10 misses per group).

## Retraining check (fixed settings: 60 trees, depth 3, lr 0.1; whole-session hold-out; mean of 5 seeds; real-only)
| | side (174) | centre (151) |
|---|---|---|
| rules alone | 148 | 111 |
| shadow model in the app (sim-trained) | 156 | 105 |
| real-only, existing 46 features | 157 (90.2 %) | 114 (75.5 %) |
| real-only, + 6 size features | 156 (89.7 %) | 115 (76.2 %) |

Size features change the result by -1 / +1 shot: nothing. (Sim + real was not run with the new features: the simulator's box sizes come from a
pinhole model scaled x1.3 to match the real ball/rim ratio, fitted to 4 videos, so its size-vs-depth behaviour is not validated.)

## Conclusion
Single-camera depth from the ball's apparent size is not usable at this box size and noise level; the model and rules are unchanged.
The depth ambiguity of front-rim misses and bounce-outs stays. Net movement could not be tried (no net detection in the recordings).
Side finding (not acted on): a real-only model with the existing features, tested on whole sessions, scores 157/174 side and 114/151 centre,
i.e. as good as the shipped sim-trained shadow model at the side and better than it and than the rules at the centre; worth a separate decision.
