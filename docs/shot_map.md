# Shot map (first version, 2026-12-05)

A top-down half court with one mark per shot (green circle = make, red cross = miss) and totals per zone
(paint, mid-range, 3-point, corner 3). **The screens and all the maths are built and tested, but live shot positions
stay empty until the detector can see people** (the current v1 ball/rim model has no person class; v2 has one,
see "What is missing").

## How a shot gets its place on the map
1. **Court calibration** (Settings > Calibrate court): the app freezes a camera picture, shown FITTED so the whole
   picture is visible (the live preview hides about half of the picture's height on this phone). The user taps the four
   corners of the key in order (1 a baseline corner, 2 the other baseline corner, 3 the free-throw corner on 2's side,
   4 the free-throw corner on 1's side), a 4x magnifier follows the finger, markers can be dragged. The court lines are then
   DRAWN over the picture from the result, so a wrong order, sloppy taps or the wrong court type are visible before saving.
   Left/right is not asked: a real camera cannot mirror the floor, so the direction of the four taps decides (tested with
   random cameras). `Homography` (4-point, normalised DLT) turns picture pixels of the floor into court metres.
2. **Who shot:** `ShooterTracker` follows the "person" boxes and picks the person the ball is near while it is slow.
3. **Where from:** `ShotLocator` takes the shooter's FEET (bottom centre of the box) from the window 0.9 s to 0.3 s before
   the release (release = attempt time - 0.3 s), so a jump doesn't lift the feet off the floor map; boxes cut by the frame edge
   are ignored; median of the window. The camera shake offset is removed first, so a nudged tripod doesn't shift the map.
4. The spot is classified into a zone (`CourtModel.zone`) and shown by `ShotMapActivity` (opened from End session > Shot map).
   Corrections ("Fix last") also fix the map. Positions are saved in the recording as `#shotpos,<attempt>,<x>,<y>`.

## Court types (Settings > Court type; values checked on Wikipedia "Basketball court")
FIBA (rectangular key, since 2010): key 4.90 x 5.80 m, 3-point arc 6.75 m, corner lines 0.90 m from the sidelines, 15 m wide.
FIBA old (trapezoid key 6.0 m wide at the baseline, 3.7 m at the free-throw line). NBA / US: key 4.88 m, arc 7.24 m,
corner lines 0.91 m, 15.24 m wide. US school courts often have a shorter arc: not modelled.

## How accurate? (simulation, `ShotMapAccuracyReportTest`; tap error in pixels of a 640-wide picture)
| tap error | behind: median / 90th % / right zone | sideline | center |
|---|---|---|---|
| 0 px | 0.15 m / 0.39 m / 97 % | 0.15 / 0.42 / 94 % | 0.17 / 0.43 / 97 % |
| 3 px | 0.27 / 0.79 / 92 % | 0.30 / 0.91 / 89 % | 0.37 / 0.97 / 91 % |
| 6 px | 0.44 / 1.55 / 88 % | 0.50 / 1.61 / 84 % | 0.65 / 1.88 / 85 % |
| 10 px | 0.62 / 2.01 / 86 % | 0.81 / 3.14 / 76 % | 1.09 / 3.09 / 77 % |
The 0 px row is only box noise on the feet (a low camera sees little depth). A finger on the fitted picture is probably 5-10 px
off, so expect roughly 0.5-1 m error and 75-88 % of shots in the right zone: good for "where do I shoot well", not for precise charts.
Accuracy falls fastest at the far end (center camera).

## Calibrating with other landmarks (added 2026-12-05, after the problem below was found)
Calibrate screen > button "Mode": **any landmarks I can see**. The app asks for up to 10 floor landmarks in the order a camera on the
court usually sees them (key corners on the baseline, middle of the baseline, 3-point corner line meets baseline, court corners, then
the nearer free-throw-line points); "Can't see it" skips one; 4 or more taps (not 3 on one line, spread over the court) are enough and
more are averaged (least squares, `Homography.fromPoints` now takes N points). LEFT/RIGHT = as seen by a player at the free-throw line
facing the basket; if all labels are swapped the fit notices the mirror image and fixes it (a real floor can't be mirrored). A tap that
is far from where the others put it is refused ("drag the wrong marker").
Simulation (`LandmarkCalibrationTest`, 150 cameras per placement, all landmarks inside the picture used):
| placement | all 4 key corners in the picture | enough landmarks | 3 px tap error: median / right zone | 6 px |
|---|---|---|---|---|
| behind | 49 % | **71 %** | 0.23 m / 94 % | 0.38 m / 90 % |
| sideline | 49 % | **61 %** | 0.27 m / 91 % | 0.44 m / 86 % |
| center | 100 % | 100 % | 0.30 m / 92 % | 0.60 m / 87 % |
Still 29-39 % of on-court set-ups have too few landmarks in the picture (aim the camera so the key is inside, or step back). Not
tried on the phone yet (the phone was not connected); the maths is covered by tests, the screen flow is not.

## Known problems
* **The four key corners are not always in the picture** (49 % of the simulated on-court set-ups): use the landmark mode above.
* A calibration holds for ONE tripod set-up: it is dropped when the camera position or picture size changes; the app does not
  detect a moved tripod beyond the small shake offset.
* Jump shots: feet taken before the jump; a shooter who steps into the shot is still placed too close to the basket.
* Court markings other than the key (3-point line etc.) are only drawn as a check, not used.

## What is missing before it shows real shots
* A detector with a `person` class: v2 trained (person mAP50 0.965) but its ball recall is worse than v1 (0.650 vs 0.760), so the plan
  is v1 for ball/rim at full rate plus the v2 (or stock) person model a few times per second. Export `03_export` first.
* Run `ShooterTracker` on those person boxes in `VisionPipeline` (hook written: `trackShooter`, `addShotSpot`; it idles while
  there are no person detections).
* Room storage / history (spots only live in memory for the session and in the recording).

Try the screens without a court: `adb shell am start -n com.benchwarmer/.MainActivity --ez ui_demo_map true` (shot map with made-up
shots) and `--ez ui_demo_calib true` (calibration on a made-up court picture).
