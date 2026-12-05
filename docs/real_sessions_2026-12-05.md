# First real court sessions, labelled by the developer (2026-12-05)

Two screen-recorded sessions with the app (v1 ball/rim detector, court calibrated, person detector on, 1280 px, phone throttled at ~9 FPS):
**middle view** (camera at half court, 107 counted attempts from 5 recording files) and **side view** (camera on the sideline, 66 counted
attempts; the app's camera tag said `center` by mistake). The developer judged every counted attempt from the saved clean frames
(`test_videos/review/shots/*.jpg`, checker page `check_shots.html`). Labels: `docs/real_session_labels_2026-12-05.csv`
(`attempt_time_key` = the attempt time in the session CSV `#shot` line). NOT measured: attempts the app never saw.

| | middle (centre) | side |
|---|---|---|
| attempts counted by the app | 107 | 66 |
| not a real shot (false attempts) | 6 (6 %) | 9 (14 %) |
| real shots | 101: 54 makes / 47 misses | 57: 27 makes / 30 misses |
| rules' raw verdict right | 68 / 101 (**67 %**) | 51 / 57 (**89 %**) |
| right after the developer's Fix-last taps during play | 85 / 101 (84 %) | 53 / 57 (93 %) |
| fake makes (app make, truth miss) | 4 | 5 |
| fake misses (app miss, truth make) | **29** | 1 |
| trained model (shadow, from simulation) right | 62 / 101 (61 %) | 53 / 57 (93 %) |

By rule reason (n | right | wrong | not a shot):
* middle: "came down without going through the ring" 36 | 28 | 4 | 4; **"timeout" 26 | 5 | 20 | 1**; "disappeared into the net" 25 | 22 | 2 | 1;
  "rolled off the side" 8 | 8 | 0 | 0; **"decided after waiting at the rim" 7 | 2 | 5 | 0**; "dropped through the rim" 4 | 2 | 2 | 0.
* side: "came down without going through the ring" 29 | 22 | 1 | 6; "dropped through the rim" 20 | 16 | 4 | 0; "dropped out of the net (not seen going in)" 6 | 4 | 1 | 1;
  "disappeared into the net" 6 | 6 | 0 | 0; "timeout" 3 | 1 | 0 | 2.

## Findings
1. **Centre view: 25 of its 29 fake misses come from the two "could not follow the ball" verdicts** ("timeout", "waiting at the rim"): the ball is tiny at
   half court and hidden by the shooter / vanishes in the net, so the rules default to miss. As "make" those verdicts would have been right 25 of 32
   (rules: 7 of 32). **Implemented:** `ShotConfig.lostBallNearRimIsMakeAtCentre` (default on, only when the camera tag is `center`; `ShotSession.centreRule`).
   Expected effect on this session: raw 68 → ~86 of 101. Based on ONE session of ONE player: re-check on the next centre session.
2. **Side view: rules already 89 %.** Errors: 5 fake makes (4 of the 20 "dropped through the rim", 1 "dropped out of the net"): probably balls passing in
   front of / behind the rim (depth ambiguity). Jeremy Park's ball-size check did NOT separate them (ball / rim width 0.62-0.68 for the 5 wrong makes vs 0.52-0.80 for the
   others, `docs/park_vision_demos.md`). Not fixed.
3. **False attempts:** 6 % (middle) and 14 % (side, mostly "came down without going through the ring" = 6 of 9; also a second ball lying on the court).
   Candidate fixes A/B from `docs/simulator.md` target exactly this; not switched on yet.
4. The simulation-trained make/miss model is NOT better than the rules in the centre view (61 % vs 67 %) and about equal on the side (93 % vs 89 %, 2 shots):
   keep it in shadow mode. Real labels now exist (173 shots) to retrain / evaluate it.
5. Ball visibility (ball boxes >= 0.4 score): during flights 37 % of frames (centre) vs 66 % (side); on the shots the developer corrected in the centre view only 23 %.
   The centre view needs a closer look at the ball (ROI detection, see CLAUDE.md plan) - the rule above is a stop-gap.
6. Housekeeping facts: changing a setting while the app runs starts a new recording file but keeps the score; the middle video spans 5 files. The side file's camera tag
   was `center` (wrong); the recording files had no pose/person info before the `#setup` line was added (commit fbd91a1).
