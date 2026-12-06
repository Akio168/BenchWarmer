# Dribble trainer, step 1: dribble counter (design)

Date: 2026-12-06. Status: step 1 IMPLEMENTED on 2026-12-06 (plan `docs/superpowers/plans/2026-12-06-dribble-trainer-step1.md`, Tasks 1-7 built and reviewed; Task 8, the phone measurements and the developer's real dribble trials, is still pending). Roadmap: Phase 5 of `CLAUDE.md`, started early at the developer's request
(Phases 3 and 4 still need the court recording to be confirmed). Second-ball rules added to DribbleCounter during review: see the class comment.

## Goal
A second mode of the app: the phone stands in front of the player; the app counts dribbles in a timed round and shows whether the dribble is alive.
Step 2 (later, own spec): virtual targets touched with the hands (pose), on the same screen.

## Decisions made with the developer
| question | decision |
|---|---|
| first version | counter first, targets in a second step on top of it |
| camera | **front camera, mirrored** (phone leaned against something about 2 m away, screen towards the player) |
| entry point | **new start screen** with two big buttons: Shot tracker / Dribble trainer (one extra tap before a court session, accepted) |
| numbers shown | dribble count + countdown timer (30 or 60 s); dribbles per second + a live (green) / dead (red) light |
| NOT in step 1 | best streak, high scores, left/right hand split, targets, levels, Room storage |

## Approach (chosen: ball only)
The ball detector finds the ball each frame; a bounce is the lowest point of its path (image y is largest), where it turns from falling to rising.
Rejected for step 1: microphone bounce detection (permission, noise; possible later as a second opinion) and pose / wrist motion (about 66-90 ms per run on this phone,
too slow and too hot).

## Components (one purpose each; plain Java where possible, so it is testable without the phone)
* `dribble/DribbleCounter` (plain Java). In: per frame `(t, balls[])` (ball boxes in upright picture pixels). Out: bounce events, `isLive(t)`, `ratePerSecond(t)`.
  * Ball choice: the detection nearest the last ball position within 3 ball widths, else the most confident one. No Kalman filter (the ball is big and close).
  * Bounce = local maximum of the ball centre y: falling by at least 0.6 ball widths before it, rising by at least 0.3 ball widths after it (confirms it a few frames later);
    time of the bounce = time of the maximum; minimum 0.18 s between bounces; an extremum with a data gap longer than 0.5 s around it is ignored.
  * Live = time since the last bounce <= clamp(2.2 x median of the last 3 intervals, 0.5 s, 1.2 s); at the start of a round: 0.8 s.
  * Rate = (bounces - 1) / (time between the first and the last bounce) over the bounces of the last 3 s; 0 with fewer than two. (Amended 2026-12-06: the first formula, n / time since the first bounce, over-estimates, e.g. 3.75 instead of 2.5 per second for bounces 0.4 s apart.)
* `dribble/DribbleRound` (plain Java). States READY -> COUNTDOWN (3 s) -> RUNNING (30 or 60 s) -> DONE. Counts only bounces during RUNNING. Final result: count, average per second.
* `ml/DribblePipeline` (Android). Owns one `YoloDetector` (the v1 ball/rim file, same asset lookup as `VisionPipeline`; rim ignored), runs it on every front-camera frame,
  feeds `DribbleCounter`, returns a small immutable result for the UI. No shot session, no pose, no person detector.
* `DribbleActivity` + `ui/DribbleOverlayView`. Front camera preview (CameraX), big count and timer, rate, live light, Start / Stop buttons. The preview is mirrored by CameraX,
  the analysis image is NOT: only the drawing of the ball marker flips x; the maths stays in unmirrored picture coordinates.
* `LaunchActivity` + `activity_launch.xml`. New launcher activity with the two buttons. `MainActivity` stays as is (explicit `am start -n com.benchwarmer/.MainActivity` keeps working).
* `camera/CameraSession`: choose the lens (back / front) when binding.
* Recording: reuse `DetectionLog` with header `camera=front` and `#bounce,<t>` lines, so a session can be replayed and compared with the developer's own count.
  `CameraPosition` (behind / sideline / center) is NOT extended: the make/miss features use its ordinal.

## Data flow
CameraX front frames -> `DribblePipeline` (YoloDetector, ball boxes) -> `DribbleCounter` -> `DribbleRound` -> `DribbleOverlayView`; the same frames and events go to `DetectionLog`.

## Open points to settle in the plan (not blockers)
* Orientation: the shot screen is landscape; a standing player at 2 m fits portrait better. Default: follow the phone's sensor (portrait and landscape); fall back to landscape only if the overlay cost is high.
* Camera resolution for the front camera (640 wide to start; the ball is big at 2 m).
* A very fast dribble (about 5 per second) at 12-14 FPS gives only 2-3 frames per bounce: may need the interpolated bottom point (parabola through the 3 lowest samples).

## Testing
* Unit tests (plain Java): simulated dribbles (bounce frequency 1.5-5 per second, 10 and 15 FPS, 30 % of detections dropped, +-8 px jitter, hand carrying the ball up and down,
  ball dropped and rolling away, a second ball lying still): counts within +-1 per 10 bounces; live light turns red within 1.2 s of the last bounce; round state machine.
* On the phone: FPS and heat of detector-only on the front camera; a real 30 s dribble, three times, against the developer's own count; the recording is replayed on the PC.

## Acceptance (step 1)
* Simulated tests as above pass; the existing 186 tests still pass.
* On the phone: at least 12 FPS; the count is within 10 % of the developer's own count in three 30 s trials; the live light goes red within about 1 s after the ball is dropped.
* The shot tracker is unchanged (still opens via the start screen, same behaviour).

## Risks
Ball hidden by the hands or blurred at fast speed (counts too low); front camera image quality; the ball detector was trained mostly on far, small balls (a big close ball may score differently:
check on real frames); heat (detector only is about 13 FPS and warm); an extra tap to reach the shot tracker.
