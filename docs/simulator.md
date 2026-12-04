# Shot simulator

Dev tool (test sources, `android/app/src/test/java/com/benchwarmer/sim/`, not in the APK) that produces
**unlimited labelled shooting sessions from any camera placement**. Purpose: (1) measure where the
make/miss RULES break at the sideline and center placements before we have real recordings there,
(2) give the future trained make/miss model training data for every placement.

**The numbers it produces are for comparing placements and finding failure modes. They are NOT the
real accuracy.** They rest on assumptions (below). Only recorded real sessions tell the truth.

## How it works
```
ShotSampler  → where the shooter stands, release, arc, throwing errors (skill)
ShotPhysics  → 3D flight: gravity, air drag, ring (steel tube), backboard, net → made / missed
CameraModel  → pinhole camera at behind / sideline / center, aimed so the ring is in the upper part
DetectorModel→ fake YOLO output per frame (misses, noise, false balls, net, body, blur) – NoiseProfile
SimSession   → timeline of N shots, written with DetectionLog = the PHONE'S CSV FORMAT + "#truth" lines
SessionEvaluator → replays any phone-format CSV through ShotSession and compares with the truth
```
Because simulated and real sessions share one file format and one replay path (`ReplayTest.replay`),
whatever we build on the simulated data (features, a classifier) can be run unchanged on real sessions.

Truth lines: `#truth,<release time>,MAKE|MISS,<kind>,<distance m>`. For REAL sessions the evaluator uses the
app's `#shot` verdicts overridden by the user's `#label` corrections (last label wins, `NOSHOT` removes a
shot) – this assumes every wrong verdict was fixed with the "Fix last" button.

## Placements
| tag | where the camera stands | picture |
|---|---|---|
| behind | on the court, 30–50° off the basket's axis, 7–11 m from the ring | 640 px wide |
| sideline | on the sideline, 6.5–8.5 m to the side | 640 px wide |
| center | half court, centre line, 11.5–13 m from the ring | 1280 px wide (the app's `Res 1280`) |

Tripod height 1.0–1.8 m, 60–72° horizontal field of view, small roll, ring placed at 12–37 % of the picture
height (rim near the top, like the real sessions). Frame times are uneven (≈ 13–17 FPS).

## What was checked
* **Camera maths** (`CameraModelTest`): from half court at 640 px the ring is ≈ 20.7 px wide and the ball
  ≈ 10 px – confirms the hand estimate in CLAUDE.md (18 / 10). The ring is in the upper part of the picture.
* **Physics** (`ShotPhysicsTest`): a perfect shot is a swish; too weak/strong/sideways misses; bank shots
  hit the board and often go in; the net slows the ball; same seed = same flight. Make rate by skill
  (good / average / beginner): ≈ 66 / 57 / 46 %.
* **Look-alike check against the 4 real test videos** (`SimCalibrationReportTest`, prints only):
  rim box width (640-px equivalent) real 28–31 px vs simulated 21–35 px; rim box width/height real 1.0–1.2 vs
  simulated ≈ 1.07; ball width / rim width real ≈ 0.7 vs simulated ≈ 0.5 → `ballBoxScale = 1.3` added
  (fitted to those 4 videos only). "Ball seen in x % of frames" is NOT comparable (simulated sessions
  include idle time between shots).

## Assumptions (all in `NoiseProfile` unless noted)
Guesses, not measurements: ball detection probability vs size (50 % at 4 px of the 320 input, max 0.95),
motion blur, 85 % hidden inside the net, 95 % hidden behind the shooter's body, rim found in 92 % of
frames, false balls (3 % of frames random; **a fixed false ball in 25 % of sessions, detected in 90 % of frames**),
ball box 1.3× the true ball. Physics simplifications: no spin, rigid ring, the net is a drag zone, random
bounce restitution, no stanchion, the ball disappears after the flight (no bouncing on the floor), no
camera shake, no people other than the shooter, no person-box output.

## First results (2026-12-05; 4 sessions × 30 shots per placement, current rules)
With the default noise profile the app notices only 43–71 % of the attempts. **Almost all of that comes from
the fixed false ball:** with `staticFalseBallSessionProb = 0` the app finds 88–92 % at every placement.
Mechanism: `BallTracker` keeps following a detection that never moves, so a real ball can't start a new
track. Real-world analogue: a second ball lying on the court. **Not seen in the 2026-11-30 session as far as we
checked – verify on real recordings before acting.**

Without the fixed false ball:

| placement | attempts found | verdict right (of found) | right (of all shots) | false attempts |
|---|---|---|---|---|
| behind | 92 % | 86 % | 79 % | 21 / 120 |
| sideline | 88 % | 89 % | 78 % | 18 / 120 |
| center | 92 % | 91 % | 83 % | 18 / 120 |

* Close shots (< 3 m) are found far less often (67–76 %) than 3–6 m or > 6 m shots (94–100 %).
* **All** false attempts happen within 8 s after a real shot: one shot counted twice (probably after a rim
  bounce lifts the ball above the rim again). Not seen in the real session either – check.
* The verdict accuracy of the shots that were found is similar at all three placements in the simulation.
  That does NOT mean the angles are equally easy: the simulation doesn't contain everything that makes
  sideline/center hard (e.g. real detector failures on a 5-pixel ball).
* make→miss and miss→make errors are both ≈ 3–8 per 120 shots.

## How to run
```
gradlew testDebugUnitTest --tests "com.benchwarmer.sim.*"            # physics + camera checks
gradlew testDebugUnitTest --tests *SimRulesReportTest                # rules vs simulation (build/sim_report.txt)
gradlew testDebugUnitTest --tests *SimRulesReportTest -Dsim.sessions=10 -Dsim.shots=60
gradlew testDebugUnitTest --tests *SimCalibrationReportTest          # simulated vs real recordings
gradlew testDebugUnitTest --tests *SimExportTest -Dsim.out=C:/.../ml/data/sim -Dsim.sessions=50 -Dsim.shots=60
```
(Exported sessions go to `ml/data/`, which is git-ignored. Don't write them into `test_videos/detections/`:
`ReplayTest` scans that folder.)

## Not done yet
* The make/miss classifier itself (features, training in Colab, Java inference). The simulator only produces the data.
* Calibration against REAL phone sessions (none recorded yet) – the biggest open question is how far the
  simulated detector behaviour is from the real one at sideline/center.
* Person boxes, camera shake, other balls and people, the ball bouncing after the shot.
