# What we can learn from Jeremy Park's `vision-demos/basketball` (read 2026-12-06)

Source: https://github.com/jeremyipark/vision-demos (Apache-2.0), folder `basketball/`. Read: README/how-it-works, `main.py`, `config.py`,
`src/shots.py`, `src/court.py`, `src/ball.py`, `src/hoop.py`, `trajectory.py`. Not read: `rim.py` internals, `history.py`, `form.py`,
`skeleton.py`, `src/env.py`, the code that passes `until`, `max_gap`, `ball_to_rim` into `judge()`. No accuracy figure is published
(one demo clip: 7 of 9 shots).

## Different path
* **Cloud + offline.** SAM 3.1 (hoop and ball masks) and ViTPose-plus-large run on the VLM Run gateway (the author's employer); a command-line
  script processes a recorded clip, 15 fps pose over the whole clip, ball tracked in windows around each shot. No on-device, no real-time,
  no heat budget. No training code or dataset.
* **Shot found from pose** (both wrists over the head after being below the shoulders), not from the ball.
* **Make/miss = rules**, no learned classifier. No camera-placement study: hoop + shooter in shot, camera still, one shooter, one ball.

## His make rule (`src/shots.py judge()`, constants in `config.py`)
1. ball seen above the rim (centre > 0.5 rim widths above the rim line);
2. crosses the rim line downward, linear interpolation, inside the middle 80 % of the rim width (`RIM_INNER_FRACTION 0.80`);
3. rising back over the rim by > 0.15 rim widths = "rimmed out" (`REBOUND_MARGIN_RIMS`);
4. **in front of the rim?** median ball size around the crossing / rim width > 1.2 x expected (`FRONT_OF_RIM_SIZE 1.2`, expected = ball 0.239 m / rim 0.49 m);
5. **net timing:** rim crossing to net bottom >= 0.15 s (`NET_MIN_SECONDS`; "~0.1 s falling past it, 0.2 s+ through it"), else "fell past the net";
6. exit x within half a rim + 0.35 rim widths (`NET_SIDE_TOLERANCE`); lost inside the net = make ("into the net");
7. every downward crossing is tried (a rim bounce that drops in counts); gaps up to 0.5 s are not interpolated beyond that.
Ball filter (`src/ball.py`): boxes whose size is off the expected ball size by > 35 % are dropped (hands, net); lone points off the neighbours' line by > 2.5 ball sizes dropped.

## His court spots without any court lines (`src/court.py`)
Pinhole camera, `f = (W/2)/tan(hfov/2)` with hfov 70 deg (iPhone 1x). Depth of the rim `z_hoop = f * 0.49 / rim_width_px`; depth of the player
`z_player = f * 0.78 * player_height / (shoulder-to-ankle px)`; sideways `x = (u - cx) * z / f`; spot = player - hoop, rotated by a manual yaw.
Manual parameters: fov, player height (default 1.75 m), yaw, 3-point radius. His own README: "an estimate, not a measurement".

## Ideas for us, with evidence status
| idea | status |
|---|---|
| Ball size relative to the rim as a depth cue ("in front of the rim") and as a filter for false balls | **Real data (our 4 videos, ball detections within 1.5 rim-box widths of the rim, score >= 0.5): ball width / our rim-box width has median 0.60 (avishah3, n=72, p10-p90 0.54-0.69) and 0.67 (two_score_two_miss, n=28, 0.56-0.80)** - fairly steady at constant depth, so a size gate / size feature is plausible. Only two clips have enough samples, similar depth. Not built. |
| Net timing and "rim crossing to net bottom" duration as a make cue (also when the ball is hidden by the net) | not built; add as features of the trained model first |
| Rebound check (rising back over the rim after the crossing) | we have roll-in / rim-out logic; compare in the simulator |
| Gravity-constrained parabola fit to the flight (entry angle, deviation = rim touch) | not built; entry angle and "off the parabola" are good model features and give rim-touch labels |
| Zero-tap court spots from rim width + shooter height + camera FOV | not built; test in the simulator against our tap calibration (0.3-0.6 m median); needs the phone camera's real FOV |
| Pose-triggered attempt (wrists over head) as a second attempt cue | later, with the 17-point pose |

## Not applicable
Cloud inference (hard constraint: on-device), offline-only processing, one-shooter assumption without a person tracker.
