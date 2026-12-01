# Court test 2026-11-30 (first real session, 20 min)

**Source:** phone screen recording `test_videos/detections/Screenrecorder-2026-11-30-19-50-22-742.mp4`
(git-ignored, 2.4 GB, 1920×864 @ ~24 fps, variable frame rate). App = roll-in/bank-shot version,
model `yolo26n_320_ballrim_v1_int8`, pose off, phone held still (outdoor court, behind/side angle,
rim near the TOP of the picture).

## Performance
- 14–16 FPS for the whole 20 min while the phone reported Thermal **SEVERE** (throttling). No crash.

## App's count
- Score at the start of the recording was already 3/4; at the end 63/85.
- **On video: 81 attempts, 60 makes, 21 misses (74%).** No double counts (each change = +1 attempt).
- Verdict times were found by watching the score text change (OpenCV script, scratch only).
  Note: screen recordings have uneven frame timing - use the video's timestamps, not frame/fps.

## Checked against the frames (rim crops around each verdict)
App overlays (yellow rim box, orange trail) hide the ball near the rim, so some can't be judged.

| App said | Checked | Result |
|---|---|---|
| MAKE | 8 of 60 (#2–5, #37, #40–42) | all real makes |
| MISS | 21 of 21 | **4 clearly makes** (#34 409 s, #55 762 s, #60 857 s, #64 906 s), **2 probably makes** (#47 627 s roll-in, #75 1038 s), 5 real misses (#1, #13, #14, #48, #77), 10 can't tell |

→ real shooting ≈ 64–66 / 81 (79–81%) vs app 74%. Errors are **makes counted as misses**.
Possible uncounted attempt around 852 s (two shots ~5 s apart, one count).

## Cause (reproduced in simulation)
The rim is near the top of the picture, so on a high shot the ball leaves the frame, comes back
just above the rim (0–1 frames) and goes straight into the net:
1. **Tracker:** a track seen in one frame has no speed; its prediction sits still and its gate
   blocked the ball when it came out under the net (90 px away).
2. **Detector:** "seen below the rim without being seen entering the ring" → MISS.

## Fixes (2026-12-02)
- `BallTracker`: a track seen only once doesn't block a confident detection elsewhere.
- `ShotDetector` "through the net, unseen": last seen ABOVE the rim ≤ `hiddenDropMaxSec` (1.5 s)
  ago, nothing seen inside the rim box, first seen again ≤ `netExitDepth` (1 rim width) under the
  box and ≤ `netExitZone` (0.5 rim width) from the centre → MAKE.
- New tests in `ShotDetectorTest` / `BallTrackerTest`; replay of the old test videos still 4/4.
- **Not yet verified on court data** - the screen recording has no per-frame detections.
  Next session is recorded by the new session recorder (`DetectionLog`), then replayed.
