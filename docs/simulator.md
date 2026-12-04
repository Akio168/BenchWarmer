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
frames, false balls (random: 3 % of frames; fixed: OFF by default, a stress scenario puts one that never moves, detected in 90 % of frames, into every session),
ball box 1.3× the true ball. Physics simplifications: no spin, rigid ring, the net is a drag zone, random
bounce restitution, no stanchion, the ball disappears after the flight (no bouncing on the floor), no
camera shake, no people other than the shooter, no person-box output.

## Results (2026-12-05; 20 sessions x 60 shots = 1,200 shots per placement, current rules, 95 % margin of error about +-2 %)
Three scenarios (the report prints all three):

**1. Clean - no false balls (the fair comparison between placements)**

| placement | attempts found | verdict right (of found) | right (of ALL shots) | make->miss | miss->make |
|---|---|---|---|---|---|
| behind | 97 % | 91 % | 88 % | 25 | 76 |
| sideline | 95 % | 91 % | 86 % | 23 | 83 |
| center | 95 % | 91 % | 86 % | 49 | 51 |

(error counts are per 1,200 shots) Close shots (< 3 m) are found much less often (behind 86 %, sideline 78 %,
center 77 %) than 3-6 m or > 6 m shots (99-100 %). **The three placements differ little in the simulation.**
That does NOT mean the angles are equally easy: the simulation does not contain what makes sideline/center
hard in real life (a real detector on a 5-pixel ball, other people, clutter). It shows where the RULES themselves break.

**2. Random false balls: 3 % of frames get a random ball-like box (an assumed rate)**
Attempts found 93 / 92 / 93 %, right of all 84 / 81 / 83 %, and **12-16 % extra "attempts"** (194 / 147 / 197 per
1,200 shots) that never happened. With the false balls switched off the extra attempts drop to **exactly 0**, so
that is their cause: a false ball seen for one frame above the rim starts an "attempt" that then ends as a MISS
("timeout" / "came down without going through the ring"). The rules require no persistence (the ball seen
moving for a few frames). Whether the real detector produces false balls at this rate is unknown.

**3. Stress: scenario 2 plus a fixed false ball (never moves) in EVERY session**
Attempts found: **2 %** at every placement. Traced frame by frame: the ball track stays on the fixed detection
(measured in every frame) and the real ball, even at confidence 0.97, lies outside the track's search window
and is never picked up. Real-world analogue: a second ball lying still on the court. **Not seen in the
2026-11-30 session as far as we checked.**

### What is established and what is not
* Established by ablation or trace: the fixed-false-ball capture (3); the extra attempts come from random false balls (2).
* **Not investigated yet:** why close shots are found less often; why 5-7 % of misses are called makes at
  behind/sideline (my guess: depth ambiguity, a ball that drops in front of the net looks like it goes through).
* **Retracted:** an earlier version of this document claimed that "about 15 % of shots are counted twice, probably after a rim
  bounce". That came from a flawed measure (shots are only 5-8 s apart, so every event is "near a shot").
  Properly classified, only 15 of 194 extra events at `behind` are a second event for a shot that already had one.
* No rule was changed because of these results. Candidate fixes to TEST on the simulator before touching the app:
  a persistence requirement for starting an attempt; re-seeding the tracker when a much more confident
  detection keeps appearing outside the gate of a track that has not moved.

## Candidate fixes (implemented but OFF by default; tested 2026-12-05)
Two robustness fixes, compared on the SAME simulated sessions (1,200 shots per placement and scenario) by
`CandidateFixesReportTest`; the real test videos must stay 4/4 with them on
(`ReplayTest.replayRealVideos_withCandidateFixes`, passes). Unit tests in `BallTrackerTest` / `ShotDetectorTest`.

* **A - persistence** (`ShotConfig.minTrackHits`, default 1 = off): an attempt only starts if the detector has seen
  the ball in at least N frames of its track.
* **B - fixed false ball** (`BallTracker.Config.staticSpotSec`, default 0 = off): a ball-like detection that stays within
  half a ball size of one spot for 2.5 s is treated as a false ball: the track is dropped and detections on that
  spot are ignored until it has not been seen for 2 s.

| scenario (placements behind / sideline / center) | current rules | A with 2 sightings + B |
|---|---|---|
| clean: attempts found | 97 / 95 / 95 % | 96 / 94 / 94 % |
| random false balls: extra attempts per 1,200 shots | 194 / 147 / 197 | 8 / 2 / 5 |
| random false balls: right of all shots | 84 / 81 / 83 % | 86 / 84 / 85 % |
| fixed false ball in every session: attempts found | 2 / 2 / 2 % | 94 / 91 / 93 % |

* B alone: no change at all in the clean and random scenarios; fixes the fixed-false-ball case (2 % -> 92-94 %).
* A with 3 sightings costs 2-4 points of attempts found without false balls; **2 sightings costs about 1 point** and
  removes almost all extra attempts. A: the cost is probably shots where the ball leaves the top of the frame and the track restarts.
  **Risk for A on real courts:** the 2026-11-30 pattern (ball leaves the frame, shows for one frame above the rim) could
  lose attempts; the simulation only partly covers it.
* **Risk for B:** a real ball held motionless for more than 2.5 s loses its first moving frames (about 1-2 frames).
* Both are verified only in simulation + the 4 old test videos. **Recommendation:** adopt B and A (2 sightings) after a
  real session confirms the false-ball and layup findings; until then they stay off.

## Limits of the evaluator on REAL sessions
For a real recording the truth list is built from the app's own `#shot` lines (plus the user's `#label` fixes).
The replay produces those same events, so "attempts found" is always 100 % and a shot the app never noticed
CANNOT appear. Missed attempts on real sessions need the user's own total count (e.g. in
`replay_ground_truth.csv`). False attempts show up only if the user marks them with a long-press on "Fix last".

## Where to put the phone (the same meaning as the simulator's placements)
* `behind`: ON THE COURT, behind the shooter, 30-50 degrees to the side of the line from the basket to mid-court,
  about 7-11 m from the basket, looking at the shooter and the hoop (the 2026-11-30 session). NOT behind the baseline.
* `sideline`: on the sideline, about 6.5-8.5 m to the side of the basket's line, looking across the court.
* `center`: at half court on the centre line, about 12 m from the basket, looking towards the shooter and the hoop; use `Res 1280`.
Tripod height 1.0-1.8 m, landscape, rim in the upper part of the picture.

## Suggested checks for the next real court session (each tests one finding)
* Leave a second ball lying still in view for a few shots (the fixed-false-ball finding).
* Take some layups / shots from under 3 m (the close-shot finding).
* Long-press "Fix last" on every "shot" that was not a real attempt, and note any shot counted twice.
* Keep your own total count of shots and makes.
Keep the rules unchanged until those come back.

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
