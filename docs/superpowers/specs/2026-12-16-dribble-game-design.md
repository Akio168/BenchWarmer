# Dribble trainer, step 2: Free mode and Star game (design)

Date: 2026-12-16. Status: design, waiting for the developer's review. Builds on step 1 (`2026-12-06-dribble-trainer-design.md`, implemented and live-tested: 106 counted vs 112 real in a 60 s round, 13-16 FPS).

## Goal
Turn the dribble screen into three modes the player picks before starting:

| Mode | What it is |
|---|---|
| **Timed** | exists: 30 s or 60 s, 3-2-1 countdown, count + dribbles per second + LIVE light |
| **Free** | new: no timer, just counts dribbles until the player taps End; summary at the end |
| **Game** | new: 60 s round. Stars fall from the top; the player catches them by touching them with a hand while keeping the dribble going |

## Decisions already made with the developer
* Catching: **either hand** counts (both wrists are tracked).
* Round: **timed score round**, 60 s, difficulty rises every 15 s. No lives, no saved levels.
* Hand tracking: **approach A** = MediaPipe Pose Landmarker (lite), already in the app, on the whole picture every 2nd frame, GPU first, in its own thread in parallel with the ball detector. At the dribble distance (about 3 m) the person fills the frame, so the full-frame pose finder works (it failed earlier only for a small, far-away shooter). Fallback if it fails on the phone: the 17-point YOLO pose that is already wired for the shooter work.
* Points only count while the dribble is **live** (brief + step 1): the stars keep falling, but a star touched while the dribble is dead disappears with no points and the screen says "keep dribbling".
* High score: one best Game score kept on the phone (SharedPreferences). No database yet (Room comes with the history screen, Phase 6).

## Components (each plain Java unless noted, unit-tested without the phone)
1. `dribble/StarGame`: the game rules. Input per update: time, the two hand circles (or none), the live flag. Keeps the falling stars (position in picture-height units, radius, fall speed), spawns new ones, detects catches, scores, levels. Output: a snapshot (stars, score, level, caught count, last catch time for a flash) for the screen. No Android imports.
2. `dribble/StarGameConfig`: every number in one place: star radius 0.075 of the picture height, hand circle radius 0.09, base fall speed 0.30 picture-heights per second, spawn interval 1.2 s, +20 % speed / -15 % spawn interval / -5 % star radius per level (every 15 s, minimum radius 0.05), 10 points per star, at most 4 stars at once, random horizontal position inside the reachable band (the middle 70 % of the width), seeded random for tests.
3. `dribble/HandTracker`: turns each pose result into two hand circles. Takes the wrist landmarks (15, 16), ignores a wrist whose visibility is low, smooths with the existing `LandmarkSmoother` (One-Euro), predicts forward by about 0.1 s using the wrist speed (clamped) to hide the pose delay (pose runs about 6-8 times a second), holds the last position for 0.3 s when a wrist is lost, then drops it. Mirrors x for the front camera (the preview is mirrored, the analysis frame is not; the same rule `DribbleOverlayView` already uses for the ball marker).
4. `dribble/DribbleRound` (extended): a Free variant with no end time (`startFree`), count only; Timed and Game keep the existing 3-2-1 countdown and timer.
5. `ml/DribblePipeline` (Android): runs `PoseEstimator` (GPU first) every 2nd frame on a worker thread, gives the result to `HandTracker`, feeds `StarGame` every frame with the latest hands and the counter's live flag, and adds the game snapshot to `FrameResult`. Pose runs only in Game mode (Timed and Free keep today's cost). If the pose thread is busy, a frame is skipped (never queued).
6. `DribbleActivity` + `ui/DribbleOverlayView` (Android): a mode choice (Timed / Free / Game) before Start; in Game mode the overlay draws the stars, the hand circles, the score, the level and the timer; a catch flashes the star; "keep dribbling" shows when the dribble is dead. Free mode shows the count and an End button, then a summary (count, time, average per second). The best Game score shows on the Game button and on the result.
7. Recording: the dribble CSV also gets `#hands,<t>,<lx>,<ly>,<rx>,<ry>` lines (picture-height units, empty when not tracked) and `#star` lines (spawn, catch with points, miss, catch-while-dead) so a round can be replayed offline to tune the radii and speeds without the phone.

## Data flow (Game mode)
camera frame -> ball detector + colour finder -> `DribbleCounter` (live flag, count) -> `StarGame`
camera frame (every 2nd) -> pose thread -> `HandTracker` (smoothed, predicted, mirrored hands) -> `StarGame`
`StarGame` snapshot -> `FrameResult` -> `DribbleOverlayView`.

## Error handling
* Pose model missing or fails to start: Game mode shows "Hand tracking unavailable" and the Game button is disabled; Timed and Free keep working.
* No hand tracked for a while (out of view, blurred): no catches possible, the stars keep falling; nothing crashes.
* Phone gets hot: Game mode lowers pose to every 3rd frame when the thermal state reaches "severe" (the Timed bar stays as is); the HUD shows the pose milliseconds.
* Rotating the screen mid-round ends the round, as in step 1.

## Testing
* Unit tests (plain Java, simulated paths): a star falls at the configured speed; a hand circle touching a star scores 10 and removes it; a miss at the bottom removes it with no points; a catch while the dribble is dead gives 0; both hands work; spawn interval, speed and radius change at 15 s, 30 s, 45 s; at most 4 stars; the round ends at 60 s; best score update; `HandTracker`: low visibility ignored, hold 0.3 s then drop, mirroring, forward prediction clamped, a jump (pose switches person) resets the filter; Free round counts and never ends by itself.
* On the phone (needs the developer): FPS in Game mode (bar: at least 10, from the relaxed shot-mode bar; the dribble bar was 12, report both), pose ms and thermal state over a 60 s round, how often a wrist is tracked while dribbling (target 80 % or more of frames), and a feel test: put the hand on a star, it is caught within about 0.3 s in 9 of 10 tries.

## Out of scope (later)
Lives, saved levels, history/Room, obstacle zones to avoid (in the brief), sounds and vibration, hand-specific challenges (left hand only), two players, and a hand finder better than wrist landmarks.

## Risks
* Pose can lose a hand blurred by fast movement or hidden behind the body; the large circles, the 0.3 s hold and the forward prediction are the mitigation, but only the phone test shows whether it feels fair.
* Pose plus the ball detector plus the colour finder in parallel will be heavier than today (13-16 FPS in Timed); the thermal fallback and the "pose every 2nd frame" setting are the knobs.
* The ball and the free hand can overlap in the picture; a wrist landmark can jump to the other arm (hence the reset on a jump).
* The pose finder was only tested offline on a screen video of your first round (wrist found in 75-83 % of frames); the live number is unknown.
