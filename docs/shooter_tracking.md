# Following the shooter (first version, 2026-12-05)

Goal (plan item B): the skeleton is shown on the shooter ALL the time. This is the plain-Java logic that
decides WHO the shooter is, WHERE to look for them, and keeps the skeleton steady. **It is not connected to the
camera or to MediaPipe yet**: it needs the `person` class of the v2 detector (training in Colab) to run live.

## The three pieces (`tracking/`, no Android code, unit tested)
* `ShooterTracker` – gets the "person" boxes of every frame and the ball. Keeps a track per person, scores each by
  how often the BALL was near them while it was slow (held, carried, just released; a ball flying past doesn't count)
  with a memory of about 2 s, and calls the best-scoring person the shooter. It changes its mind only when someone is
  clearly better (margin 0.25), and keeps reporting the shooter's last box for 0.7 s if the detector misses them.
  With no ball information yet, the biggest (closest) person is the guess.
* `CropPlanner` – a 3:4 rectangle around the shooter (30 % margin sideways, 15 % up and down), clamped to the
  frame, at least 96 px high, and it does not move or resize for small box jitter. This crop is what the pose model
  will get: the pose model's own person finder shrinks the whole picture to about 224 px and misses a distant player;
  on a crop the player fills the picture. (Whether this also fixes "pose struggles when he faces the camera" is NOT known yet.)
* `LandmarkSmoother` – a One-Euro filter on the 33 landmarks (strong smoothing when a joint is still, little when it
  moves fast), holds the last skeleton 0.5 s when the pose model gives nothing, fades it out over 0.7 s, restarts after a gap of 1 s.

## Simulated results (4 sessions x 20 shots per row; `ShooterTrackingReportTest`)
The simulator now also produces person boxes (the shooter, who walks to the next spot after each shot, plus 0-2
bystanders who wander slowly; assumed detection rates). Share of frames in which the tracker's box is on the TRUE shooter
(IoU >= 0.4):

| placement | alone | 1 bystander | 2 bystanders |
|---|---|---|---|
| behind | 98 % | 80 % | 87 % |
| sideline | 99 % | 97 % | 96 % |
| center | 98 % | 90 % | 88 % |

The tracker outputs a box in ~100 % of the frames; the crop's centre lies on the shooter in 91-100 %. Wrong
changes of shooter: 0 alone, 3-11 per 80 shots with bystanders.
Earlier versions of the test showed two things worth knowing: with a TELEPORTING shooter the tracker looked far worse
(52-67 % with bystanders; a real person never teleports), and giving "ball near me" credit to a ball merely flying past a
bystander caused many wrong choices (fixed by the speed condition).

## Limits
* Simulated people are boxes with assumed detection rates; real detectors, crowds, referees and overlapping people are not covered.
* The shooter is whoever the ball is near: someone catching a pass or a rebounder carrying the ball becomes the "shooter".
* Not built yet: running MediaPipe on the crop (`PoseEstimator` on a cropped Bitmap), mapping landmarks back to frame coordinates,
  drawing the smoothed skeleton, scheduling pose every 2nd-3rd frame, and measuring FPS / heat / skeleton coverage per
  facing direction on the phone. Needs the v2 model (person class) for live use; for a first try the stock COCO model also detects people.
