# BenchWarmer — Project Brief for Claude Code

On-device (edge AI) basketball training app for Android. The phone's camera watches the
player, a computer vision model runs **locally on the phone** (no server), and the app:

1. **Shot tracker** – detects shot attempts and whether each was a make or a miss, in real time,
   and shows live accuracy (makes / attempts, %).
2. **Shot map** – a top-down half-court chart marking where each shot was taken from
   (green = make, red = miss), with per-zone percentages.
3. **Dribble trainer** – a game mode where virtual targets/obstacles appear on screen and the
   player must touch them with a hand while keeping the dribble going, earning points.

Project status: **Phase 3 in progress – updated 2026-12-02** (first court session analysed, swish fix + session recorder done and waiting for a recorded court session; model v2 = ball+rim+person still not trained; see "2026-12-02" and "▶ STOPPED HERE" at the end of the Progress log).
The developer is **learning Java and Android** — explain
non-obvious Java/Android concepts briefly in comments and in chat, and prefer clear code over
clever code.

---

## Hard constraints (do not change without asking)

| Area | Decision |
|---|---|
| App language | **Java only** for app source (no Kotlin files in `src/`). Gradle build scripts may use the Android Studio default (Kotlin DSL `.kts`). |
| Platform | Native Android app, built in Android Studio. minSdk 26, target latest stable SDK. |
| Target device | **Redmi Note 13 4G** — Snapdragon 685, Adreno 610 GPU, 6–8 GB RAM. This is a mid/low-tier chip: every model and pipeline choice must be benchmarked on it. |
| Inference | 100% on-device. No cloud inference, no network required to play. |
| ML training | Python in **Google Colab** (free T4 GPU). Training code lives in `ml/` as notebooks + scripts. Nothing heavy is trained locally. |
| Performance budget | Camera preview ≥ 24 FPS; detection ≥ 10 FPS end-to-end in shot mode (relaxed from 15 on 2026-12-13 by the developer: the Snapdragon 685 throttles to 11-14 FPS and every real session was recorded at that speed); the app must finish a 20-min session without crashing or shutting down - the phone reaching Android's "severe" thermal state is accepted on this hardware (was: must not overheat). |

---

## Technical architecture

### On-device models
- **Object detector (custom-trained):** Ultralytics YOLO nano (`yolo26n` or `yolo11n`), classes:
  `ball`, `rim`, and optionally `person`. Exported to **LiteRT (`.tflite`)**, INT8-quantized,
  input size **320×320** to start (try 416 only if FPS allows).
  - Export: `model.export(format="litert", quantize=8, data="data.yaml")`
    (falls back to `format="tflite", int8=True` on older Ultralytics versions).
  - Export must run on Linux x86_64 — i.e. in Colab, not on Windows.
- **Pose model (pretrained, no training):** **MediaPipe Pose Landmarker (lite)** via the
  MediaPipe Tasks **Java** API. Used for: feet position (shot map), wrists/hands (dribble game),
  and shooting-motion cues.
- Runtime: LiteRT Java API. Try GPU delegate first, fall back to XNNPACK CPU (4 threads).
  Log which delegate is active and per-frame latency.

### App pipeline (per camera frame)
```
CameraX (ImageAnalysis, YUV, KEEP_ONLY_LATEST)
  → resize/letterbox to 320×320
  → YOLO detector  ─┐
  → Pose landmarker ─┤ (pose can run every 2nd frame to save compute)
                     ↓
  Tracker (ball track with simple Kalman/centroid tracker, rim position smoothed)
                     ↓
  Mode logic:  ShotDetector  |  DribbleGame
                     ↓
  OverlayView (Canvas drawing) + Session stats → Room database
```

### Shot detection logic (rule-based, on top of detections)
- Phone on a tripod, side/behind-angle view where both shooter and rim are visible. Camera is
  **fixed** during a session.
- **Attempt:** ball leaves the shooter's hands (ball–wrist distance increases) and rises above
  shoulder height.
- **Make:** the ball's trajectory passes *above* the rim box, then crosses the rim box
  *downward* through its center region, then appears below the rim.
- **Miss:** attempt detected but no make within ~2 s, or ball bounces away from rim region.
- Keep the thresholds in one config class so they're easy to tune. Write unit tests for this
  logic using recorded ball-position sequences (pure Java, no Android dependency).

### Shot map
- **Calibration step** before a session: user taps 4 known court points on the camera image
  (e.g. the 4 corners of the paint/key). Compute a **homography** (image → court coordinates).
- Shot location = player's feet midpoint (pose ankles) at the moment of release, projected
  through the homography onto a standard half court (FIBA dimensions by default).
- Render the half court with Canvas; dots colored by result; zone stats (paint, mid-range,
  3-pt, corners).

### Dribble trainer
- Phone placed in front of the player (front or rear camera, user chooses).
- Targets spawn at random screen positions inside reachable zones; touching = wrist/hand
  landmark enters the target circle. Obstacles = zones the hand must avoid.
- Points only count while dribbling is "live": the ball must keep bouncing (detected vertical
  oscillation of the ball track). Losing the dribble pauses scoring.
- Game modes: timed (30/60 s), levels with increasing speed/target count. Save high scores.

### Persistence
- Room (SQLite) entities: `Session`, `Shot(x, y, made, timestamp)`, `DribbleRun(score, duration)`.
- History screen: past sessions, accuracy trend.

---

## Repository layout (to be created)
```
benchwarmer/
├── CLAUDE.md
├── README.md
├── android/                 # Android Studio project (Java)
│   └── app/src/main/
│       ├── java/com/benchwarmer/
│       │   ├── camera/      # CameraX setup, frame conversion
│       │   ├── ml/          # Detector, PoseEstimator, model loading, benchmarks
│       │   ├── tracking/    # BallTracker, Kalman filter
│       │   ├── shots/       # ShotDetector, Homography, ShotMapView
│       │   ├── dribble/     # DribbleGame, targets, scoring
│       │   ├── data/        # Room entities, DAOs
│       │   └── ui/          # Activities/Fragments, OverlayView
│       └── assets/          # detector.tflite, pose_landmarker_lite.task
├── ml/
│   ├── notebooks/           # Colab notebooks (01_dataset, 02_train, 03_export, 04_eval)
│   ├── scripts/             # reusable .py (dataset merge, export, benchmark)
│   ├── configs/             # data.yaml, training hyperparams
│   └── README.md            # how to run in Colab
└── docs/                    # decisions, benchmark results, calibration notes
```
Large files (datasets, weights) are **not** committed — they live in Google Drive. Only the final
`.tflite` used by the app goes into `android/app/src/main/assets/` (or is downloaded by a script).

---

## ML workflow (Colab)
1. **Dataset:** start from public basketball ball/rim datasets (e.g. Roboflow Universe, YOLO
   format), then add frames from the developer's own court footage, filmed from the same tripod
   angle the app will use. Label with Roboflow or CVAT. Target ≥ 1,500 labeled images to start.
2. **Train:** YOLO nano, imgsz=320 (also try 416), ~100 epochs on T4, save to Drive.
3. **Export:** LiteRT INT8 with calibration data; also keep an FP16 version for comparison.
4. **Evaluate:** mAP for `ball` and `rim` separately (small fast ball is the hard class);
   then benchmark on the phone.
5. Notebooks must: mount Drive, be re-runnable top to bottom, and checkpoint so a Colab
   disconnect doesn't lose progress.

---

## Build roadmap (work in this order)
- **Phase 0 – Setup:** repo, Android Studio project, CameraX preview on the phone.
- **Phase 1 – Edge AI proof:** run a stock YOLO nano `.tflite` + MediaPipe Pose on the
  Redmi Note 13; show boxes/landmarks; display FPS and latency. *Decide model size here.*
- **Phase 2 – Custom detector:** dataset + Colab training of ball/rim model; swap it in.
- **Phase 3 – Shot tracker:** tracker + make/miss logic + live accuracy HUD. Test with recorded videos.
- **Phase 4 – Shot map:** calibration UI, homography, court view, Room storage.
- **Phase 5 – Dribble trainer:** targets, collision, dribble-alive check, scoring, levels.
- **Phase 6 – Polish:** history screen, settings, thermal/battery testing, README.

Don't start a phase until the previous one runs on the real phone.

---

## Working rules for Claude Code
- Ask before changing any "hard constraint" above or adding a new major dependency.
- Keep CV/game logic in plain Java classes with no Android imports, so it's unit-testable
  (JUnit). Android-specific code stays in `camera/`, `ui/`, `data/`.
- Every model change must be followed by an on-device benchmark note in `docs/benchmarks.md`
  (model, input size, quantization, delegate, ms/frame, FPS).
- Never block the UI thread; inference runs on a background executor.
- When generating Colab code, write it as notebooks in `ml/notebooks/` (or `.py` in
  `ml/scripts/` called from notebooks). If a Colab MCP connection is available, use it to run
  them; otherwise tell the developer exactly what to run.
- Licensing note: Ultralytics YOLO is AGPL-3.0 — fine for a personal/open-source learning
  project; flag it if the project is ever going commercial.

---

## Progress log
**2026-11-08 — Phase 0 complete**
- Repo at `C:\Users\linsh\Projects\BenchWarmer` (moved out of OneDrive to avoid sync/file-lock issues). `git init` done. (First commit made 2026-11-10 at the end of Phase 1, on `main`.)
- Android project in `android/` (Empty Views Activity, Java, package `com.benchwarmer`, minSdk 26, targetSdk 37, AGP 9.5.1).
- CameraX 1.6.2 live preview + analysis-FPS readout runs on the Redmi Note 13 (model 23124RA7EO). Code: `camera/CameraSession.java`, `camera/FpsCounter.java` (+ JUnit test), `MainActivity.java`.
- Baseline camera FPS not yet recorded in `docs/benchmarks.md` — ask the developer for the number.
- Build from CLI: set `JAVA_HOME=C:\Program Files\Android\Android Studio\jbr`, then `android\gradlew.bat assembleDebug testDebugUnitTest`.
- Emulator and system images were deleted to save disk space (~28 GB free on C:). Always test on the real phone; don't create emulators.
- Xiaomi phone setup done: USB debugging + "Install via USB" are on.
- **Next:** Phase 1 — stock YOLO nano `.tflite` + MediaPipe Pose on device, boxes/landmarks overlay, ms/frame + FPS, pick model size.

**2026-11-10 — Phase 1 complete**
- Baseline camera FPS recorded: 30.5 (640×480).
- Added MediaPipe tasks-vision 1.2.2 + LiteRT 2.3.2 (`CompiledModel` API; GPU → GPU+CPU → CPU fallback). Code in `ml/` (`VisionPipeline`, `YoloDetector`, `PoseEstimator`, pure-Java `YoloOutputParser`/`Letterbox`/`MovingAverage` + tests), `ui/OverlayView`, `camera/FrameConverter`.
- Benchmark screen: "Switch YOLO" / "Switch pose" buttons cycle model × accelerator; HUD + logcat tag `Bench` show ms/frame, active accelerator, thermal status.
- Pose runs on device. First numbers were taken while the phone was thermally SEVERE (throttled) → invalid, re-measure cool.
- Stock YOLO `.tflite` files: exported with `ml/notebooks/00_export_stock_yolo.ipynb` in Colab → Drive `MyDrive/BenchWarmer/models/stock/` → copied into `android/app/src/main/assets/` (git-ignored).
- `adb shell input tap` is blocked on this Xiaomi unless "USB debugging (Security settings)" is enabled.
- Stock models exported (Ultralytics now has no FP16 export → FP32 + INT8). Exports are **NCHW** input [1,3,320,320], output [1,84,2100] for both yolo11n and yolo26n (`YoloDetector.CHANNELS_FIRST = true`).
- Scripted benchmarks: `adb shell am force-stop com.benchwarmer` then `am start -n com.benchwarmer/.MainActivity --ei detector N --ei pose M` (indexes logged under `Bench`). Must force-stop first or the extras are ignored.
- First real benchmark (see `docs/benchmarks.md`): INT8 ≈ 54 ms vs FP32 ≈ 90 ms; GPU-only fails → GPU+CPU no faster than CPU; pose ≈ 80 ms; phone hits thermal SEVERE in < 1 min while fast-charging. **Decision so far: nano, 320, INT8, CPU.** yolo11n vs yolo26n undecided (same speed).
- Speed fixes done: reused Bitmaps; no separate rotation (YOLO folds rotation into its letterbox matrix, pose rotates its own copy on the pose thread); pose runs on its own thread in parallel with YOLO. Input size per model read from file name (`ModelInfo`, e.g. `_256_`).
- **Phase 1 result: ~15 FPS** with yolo26n 320 INT8 on LiteRT GPU+CPU + pose lite on GPU every 3rd frame (now the app default). GPU-only YOLO fails to compile on the Adreno 610. Pose (~75–90 ms) is the bottleneck.
- **20-min heat test (unplugged) done:** thermal SEVERE after ~4.8 min, avg 12.3 FPS (12.1 while throttled), no crash. Fails the ≥15 FPS / no-overheat budget → pipelines must be mode-specific and "lazy" (see `docs/benchmarks.md`). Wi-Fi adb: `adb tcpip 5555` + `adb connect 10.32.6.155:5555` (IP may change).
- **Phase 1 decisions:** YOLO nano at **320, INT8**, LiteRT GPU+CPU (GPU-only fails on Adreno 610); pose lite on GPU, throttled (every 3rd frame); pose and YOLO in parallel threads. yolo11n vs yolo26n: same speed → choose by Phase 2 accuracy (`ball` mAP). 256 input: export prepared in the notebook, benchmark alongside the custom model.
- **Carried forward (not Phase 2 work):** sustained load is too high (SEVERE after ~5 min). Phase 3/5 must use mode-specific "lazy" pipelines: shot mode = YOLO, pose only around a shot; dribble mode = pose + light ball check; low rate when no ball. Fix the heat-test script's temperature parsing (it read cached values).
- **First git commit** made (Phase 0 + Phase 1 work). Model files (`*.tflite`) stay git-ignored; `pose_landmarker_lite.task` is committed so the app builds as-is.

**Phase 2 plan (agreed with the developer)**
- Developer: create a Roboflow account (keep the API key in Colab, never in chat/repo); film 10–20 min of tripod footage (landscape, side/behind angle, rim + shooter in frame, makes/misses/airballs, several spots, the real lighting).
- Claude: notebooks `01_dataset` (public Roboflow ball/rim data + frame extraction ~1 in 10 + merge), `02_train` (GPU T4, yolo11n + yolo26n, checkpoint to Drive), `03_export` (INT8 .tflite at 320, plus 256), `04_eval` (ball vs rim mAP separately).
- **Labeling is semi-automatic:** rim labeled once per clip and copied to all frames (fixed camera); ball pre-labeled by Roboflow auto-label / text-prompted detector (Grounding DINO or YOLO-World) / a first model trained on public data; developer only reviews and corrects; scripts flag suspicious labels (missing ball between frames, odd box sizes, moving rim). Target ~300–500 own images + public data ≥ 1,500 total.
- Can start on public data only, before the developer's footage exists.

**2026-11-11/12 — Phase 2 in progress**
- `01_dataset`: Roboflow Universe sources `computer-vision-d5fjh/basketball-detection-dn6fg` v4 (`ball`, `basket`→rim) + `personal-project-effcw/basketball-hoop-ball-and-player-5axdt` v1 (`ball`, `hoop`→rim). Arizona "Basketball Shooting Robot" rejected (only v1, rim-only labels → unlabeled balls). Notebook skips any source missing ball or rim. Result `MyDrive/BenchWarmer/datasets/bw_ballrim_v1.zip`: 8,798 images (train 6,920 / val 1,241 / test 637), ~7.9k ball + ~9.7k rim boxes; ball median width 14 px at 320, 23% under 8 px. Credits in `docs/datasets.md`.
- `02_train` (T4, 100 epochs, 320, from COCO weights, ~70 min each). Test set: **yolo26n ball mAP50 0.832 (P 0.945, R 0.760), rim 0.994**; yolo11n ball 0.819 (R 0.724), rim 0.993. **yolo26n chosen.** mAP plateaued ~epoch 60. Weights: `MyDrive/BenchWarmer/runs/yolo26n_320_ballrim_v1/weights/best.pt`. Ball recall (misses ~1 in 4, likely small/blurred) is the weak spot → own footage + tracker in Phase 3.
- Notebook generators live in `ml/scripts/nbgen/make_0X.py` (edit those, then regenerate the `.ipynb`).
- App: labels chosen by file name (`ModelInfo.labelsForFileName`: "ballrim" → ball/rim, else COCO); default detector prefers `yolo26n_320_ballrim*`.
- `03_export` done: `MyDrive/BenchWarmer/models/ballrim_v1/yolo26n_{320,256}_ballrim_v1_int8.tflite` (in `assets/`, git-ignored). INT8 test: 320 ball mAP50 0.821 / R 0.762, rim 0.994; 256 ball 0.746 / R 0.673.
- **Runs on the phone** as the app default: 320 YOLO ~51–58 ms (14.5–16.9 FPS alone), 256 ~35 ms (22.8 FPS); with pose every 3rd ≈ 14 FPS. Live test on a video: ball 86%, rim 90%; ball hidden in the net not detected.
- Committed and pushed to GitHub (`deccd51` + this log update).

**2026-11-12 stop list (Phase 2 leftovers – items 1–4 still open)**
- Done in Phase 2: dataset v1, training, export, model running live in the app (default detector).
- **Open items (not started):**
  1. Developer films own footage on a real court (tripod, landscape, side/behind, rim + shooter in frame, makes/misses, 10–20 min). One session can serve both Phase 2 v2 training images and Phase 3 test videos.
  2. Real-hoop test of `ballrim_v1` on the phone (so far only tested on a video on a monitor).
  3. Semi-automatic labeling pipeline for own footage (frame extraction, rim once per clip, ball pre-labels, label checks) → `ballrim_v2` training + compare with v1.
  4. `04_eval` notebook (which balls are missed: size/blur breakdown).
- Decided 2026-11-14: Phase 2 = "v1 done"; own footage / v2 stays open and runs alongside Phase 3.
- Housekeeping: developer should empty Google Drive trash (temporary `tmp-share …tflite` copies). Optional: delete `MyDrive/BenchWarmer/datasets/raw/basketball-shooting-robot-v1` (rejected dataset).

**2026-11-14 — Phase 3 started (shot tracker)**
- Defaults chosen by Claude (developer said "start", didn't pick; all easy to change): recommended camera angle behind-and-to-the-side (~30–45°); **attempt detected from the ball alone** (ball centre rises above rim top by 0.25× rim width) – no pose in shot mode, for heat; pose may be added later as an extra cue (differs from the original brief's wrist rule); landscape mode to be added with the HUD; target ≥ 90% attempts detected, ≥ 90% make/miss correct on real test videos.
- New pure-Java code: `tracking/KalmanAxis` (constant-acceleration Kalman per axis), `tracking/BallTracker` (gating, coasting ≤ 0.5 s, start score 0.45), `tracking/RimTracker` (median of 15, locks after 10), `shots/ShotConfig` (all thresholds), `shots/ShotDetector` (state machine IDLE → IN_FLIGHT → IN_RIM → COOLDOWN), `shots/ShotEvent`, `shots/ShotStats`.
- Tests: `BallTrackerTest` (6), `ShotDetectorTest` (12) using `BallPathSim` (exact projectile paths at 15 FPS, random missed frames, net occlusion, false balls). Cases: clean make, short/long miss, airball, rim-out, make hidden by net, make/miss with 30% dropped frames (20 seeds each), false ball elsewhere, dribbling ≠ attempt, two shots in a row. All 40 unit tests pass.
- Lessons from the sim: at 15 FPS a falling ball moves ~40 px/frame vs a ~15 px rim box → crossings are judged by interpolation between frames; "dropped past rim height outside the rim" → miss; "reappears below the rim within 0.35 s of entering" → make even if it drifted sideways.
- **Landscape mode done:** `MainActivity` is `screenOrientation="sensorLandscape"` (works even with the phone's auto-rotate off). Before, a sideways phone gave the model a rotated court → rim never detected (balls are round so still found). Frames are now 640×480 upright.
- **Live tests through a monitor (videos of courts):** ball found; rim only ~36% (moiré stripes + far, small hoop) – below `RimTracker.minScore` 0.5. Use the offline replay for fair numbers. Info HUD covers the top-left of the picture (where the hoop often is) → make it smaller/hideable.
- **Pose finding:** MediaPipe pose lite finds people close to the camera (67 ms tracking) but NOT a small, distant player in court videos (~107 ms = detector re-running, nothing found). Not needed for Phase 3 (ball-only). **Phase 4 shot map needs plan B** for the shooter's feet (e.g. pose on a zoomed crop around the player's YOLO/person box, or user-tapped position).
- **Test videos (third-party, no licence – private testing only, git-ignored in `test_videos/`):** chonyy/basketball-shot-detection `one_score_one_miss`, `two_score_two_miss`, `three_score_two_miss` (ground truth in names), `raw3`, `raw5`; avishah3 `video_test_5` (indoor, behind-side angle). All 960×540@30, tripod, landscape. Rim ≈ 25 px wide (≈ 8 px at 320) → small-object stress test; idea for later: run YOLO on a crop around the locked rim.
- **Offline replay harness:** `ml/notebooks/05_video_detections.ipynb` (generator `ml/scripts/nbgen/make_05.py`) runs the phone's INT8 model at 15 FPS over the videos (downloads them itself) → CSVs in `MyDrive/BenchWarmer/datasets/video_detections/ballrim_v1_320/`. Copy CSVs to `<repo>/test_videos/detections/`; `ReplayTest` (JUnit, skips if folder missing) replays them through RimTracker → BallTracker → ShotDetector and compares with `src/test/resources/replay_ground_truth.csv`. Report only, no assert yet.
- **First replay results → fixes (all verified frame-by-frame on the videos):**
  - Rim boxes from our model cover ring + net (~44×39 px), so the ring is at the TOP: `ShotConfig.rimLineFraction = 0.25`.
  - Entering the ring = ball SEEN at the top of the ring, inside the central part, moving down at ≥ `minEntrySpeed` (3 rim widths/s) – a ball rolling across the rim after the backboard doesn't count; a ball hidden by the net right after entering does.
  - Ball seen below the rim without ever entering the ring → miss (from the side, a ball in front of the rim can look "under" it). Removed the "crossed outside" flag.
  - Make/rolled-off decided by where the ball crosses the rim-box bottom, interpolated between the last SEEN point above it and the first seen below (robust to missed frames). Removed `quickDropSec`.
  - Predictions (unmeasured points) can drift (ball slowed by the net) → only measured points decide entering/leaving.
  - `BallTracker.maxGateBallSizes = 6` caps the search gate (it had jumped to a static false "ball" 230 px away while coasting).
  - Cooldown ends early for a new shot: ball seen rising > `newShotDistance` (2 rim widths) from the rim (quick follow-up shot was missed).
- **Replay now: 3/3 labelled videos correct shot-by-shot** (1/1, 2/2, 3/2). raw3/raw5: rim almost never detected (22% / 1% of frames) → no verdicts (model issue, other hoop/angle). avishah3: 30 attempts, 17 makes / 13 misses – ground truth not counted yet. 42 unit tests pass.
- Debug tools: `ReplayTraceTest` (`-Dreplay.video=NAME -Dreplay.from=S -Dreplay.to=S`, prints per-frame track/rim/phase); scratchpad scripts extracted zoomed hoop frames with OpenCV (`python -I`).
- avishah3 (developer counted: all 30 shots are makes) first came out 17/13: the video is cut from several takes, the rim moves (x≈356 → 334 → 384 px) and `RimTracker` stayed locked on the first spot. Fix: re-lock after `framesToRelock` (8) consistent detections elsewhere, or only `framesToRelockWhenStale` (3) when the locked rim hasn't been confirmed for `staleFrames` (15 ≈ 1 s). Risk to watch: a background hoop could steal the lock if the real rim is undetected for > 1 s.
- **Replay now 4/4 labelled videos correct** (1/1, 2/2, 3/2, 30/0) and `ReplayTest` ASSERTS this (regression guard; still skips when `test_videos/detections/` is absent). 44 unit tests pass. raw3/raw5 unlabelled and rim mostly undetected.
- Detection CSVs kept in `test_videos/detections/` (small); the downloaded videos themselves can be deleted (re-download from the GitHub URLs in `05_video_detections` if needed).
- **Live app wired (2026-11-14):** new pure-Java `shots/ShotSession` (RimTracker → BallTracker → ShotDetector + ShotStats + 20-point ball trail; `snapshot()` for the UI). Used by BOTH `VisionPipeline` (every frame, t = camera timestamp) and `ReplayTest` (still 4/4). Screen: score "makes / attempts  %" top-right, MAKE!/MISS banner fading over 1.5 s, locked rim in yellow, orange ball trail (dot filled = seen, hollow = predicted), "Reset score" button, info box shows one line and toggles to full benchmark on tap. Pose is now OFF by default (`DEFAULT_POSE_OPTION = 4`) – shot mode doesn't need it; YOLO-only ≈ 13 FPS. Shots are logged under logcat tag `Bench` ("Shot: MAKE at … → m/a").
- First live test (handheld, phone filming the avishah3 video on the monitor): 30/30 attempts, 20/30 makes; misses were "timeout"/"no ring" caused by camera shake moving the rim box. Committed `d35486e`.
- **A. Motion compensation:** `RimTracker` now keeps a fixed reference rim after locking plus a camera offset (smoothed 0.6) from every rim detection of the same size (±30%); `ShotSession` shifts ball detections by −offset before tracking and draws everything at +offset. Tried freezing the offset while the ball is near the rim → made shaky shots worse (camera keeps moving then); removed – the size check covers half-covered rim boxes. `ShotSessionTest`: make/miss with ±16 px simulated shake (10 seeds each) pass with compensation and FAIL without it (verified by switching it off).
- **B. "Hold the phone still":** `tracking/ShakeDetector` (pure Java, hysteresis: moving > 0.6 rad/s smoothed, steady after 0.5 s < 0.25 rad/s; `ShakeDetectorTest`) fed by `camera/MotionMonitor` (gyroscope, 50 Hz, started/stopped in onResume/onPause). While moving: `ShotSession` keeps tracking but counts nothing and drops the shot in progress; overlay shows a yellow "Hold the phone still - counting paused" banner.
- 51 unit tests pass; replay still 4/4.
- **Live re-test with A+B** (same handheld monitor setup): 30/30 attempts, **26/30 makes** (was 20/30); timeouts 6 → 0; remaining 4 errors = 3× "came down without going through the ring", 1× "rolled off the side" (fast hand movement / blur). Steady replay of the same video: 30/30. Tripod still recommended.
- Not yet: lazy shot-mode pipeline (slow down when no ball), real accuracy on own court footage.

**2026-11-14 stop list (superseded by 2026-11-20 below)**
- Last commits: `6c2ce1f` (motion compensation + shake pause), `1cfa47e` (README up to date). All pushed; working tree clean.
- Test videos deleted from the PC (re-download URLs are in `ml/notebooks/05_video_detections` / `make_05.py`); `test_videos/detections/*.csv` (200 KB, git-ignored) kept so `ReplayTest` keeps running (4/4).
- Phase 3 done so far: tracker + make/miss logic, landscape mode, live HUD (score, MAKE!/MISS, trail, Reset), motion compensation, gyroscope "hold still" pause.
- **Open (Phase 3):**
  1. Confirm on the phone that the yellow "Hold the phone still" banner appears when waving the phone (only unit-tested so far; lower `ShakeDetector.movingAbove` if it never shows).
  2. "Lazy" shot mode for heat: run YOLO at a low rate when no ball is in view, full rate when it appears; then repeat the 20-min heat test (fix the temperature parsing in the script first).
  3. Accuracy on the developer's own court footage (tripod, landscape, behind-side angle) – needed to call Phase 3 done; same session gives Phase 2 v2 training frames.
- **Open (Phase 2 leftovers):** own footage → semi-automatic labelling → `ballrim_v2`; `04_eval` notebook; raw3/raw5-style hoops (angled backboard) are barely detected by v1.
- Housekeeping for the developer: empty Google Drive trash (temporary `tmp-share …` copies of models/CSVs).

**2026-11-20 — roll-ins and bank shots**
- Developer's first real-court test (handheld, no tripod yet, nothing recorded): simple shots work well; **bank shots and rim-bounce-then-in shots** often missed.
- Causes (by reasoning + simulation, no court data): a slow drop from the rim never passes the fast entry check (`minEntrySpeed`) → "came down without going through the ring"; long rattles hit the 2.5 s timeout; after a backboard bounce the Kalman prediction kept going into the board, so the reappearing ball fell outside the gate and the key frames were lost.
- Fixes:
  - `ShotDetector` "rolled in" path: in IN_FLIGHT, if the ball was seen around the rim (|dx| ≤ 0.75 w, from 2 ball sizes above the rim to its bottom) and is then seen below the rim box, it's a make only if its last point above the box bottom was at ring height AND within `rollInZone` (0.3 w) of the centre AND it crossed the box bottom within 0.3 w of the centre. Front/back-edge roll-offs fail this (the real backboard roll-off in three_score_two_miss stays a miss).
  - Rolled in and hidden by the net: last seen at ring height in the middle, moving down, after rim contact, unseen for `occlusionMakeSec` → make.
  - Timeout extended while the ball is still at the rim (contact within 0.5 s), hard cap `maxShotSec` 4 s.
  - `BallTracker` bounce re-acquire: no detection in the prediction gate but one within `maxGateBallSizes` ball widths of where the ball was last SEEN → restart the track there.
- New tests: roll-in off the front rim, 1.8 s rattle, roll-in hidden by the net, roll-off the front rim (must stay a miss), bank shot (visible / hidden at the backboard), tracker bounce re-acquire. 58 tests pass; replay still 4/4.
- Still unverified on a real court. Suggested: a session recorder (save per-frame detections to a CSV on the phone, pull via adb, replay on the PC) for the next court test – developer chose not to build it yet.

**2026-11-20 — model v2 = ball + rim + person (prepared, not trained yet)**
- Why: MediaPipe pose can't find a distant player (its person finder sees the whole frame shrunk to ~224 px). Running pose more often doesn't help. Plan: YOLO finds the person → crop/zoom around them → pose on the crop. Needed in Phase 4 (shot map: feet), not Phase 3. Pose stays off in shot mode.
- **Naming change:** v2 = public data + `person` class (trainable now); the developer's own court footage becomes **v3** (people must be labelled there too).
- Notebooks (generators in `ml/scripts/nbgen/`): `01_dataset` builds `bw_ballrimperson_v2.zip` with `TARGET_CLASSES = ['ball','rim','person']` (`person`←dn6fg `person`, `player`←effcw `player`); `02_train` (`TAG = 'ballrimperson_v2'`, yolo26n only), `03_export` → `MyDrive/BenchWarmer/models/ballrimperson_v2/yolo26n_{320,256}_ballrimperson_v2_int8.tflite`, `05_video_detections` uses the v2 model. Merge tested locally on fake data. v1 can be rebuilt by switching the names back.
- App: `ModelInfo.labelsForFileName` → "ballrimperson" = ball/rim/person (checked before "ballrim"); default detector prefers `yolo26n_320_ballrimperson*`, else v1; person boxes drawn green; `ShotSession` ignores person. 58 tests pass.
- **Next:** developer runs `01_dataset` (CPU) → `02_train` (T4, ~70 min) → `03_export` (CPU); then copy the .tflite into assets, compare ball/rim accuracy with v1 (must not get worse), benchmark on the phone, re-run `05` + replay (must stay 4/4).

**2026-12-02 — first real-court session analysed + session recorder**
- Developer recorded the phone SCREEN during a 20-min real session (2026-11-30, phone held still, rim near the top of the picture). Full analysis: `docs/court_test_2026-11-30.md`. 14–16 FPS all session at thermal SEVERE. App: 81 attempts / 60 makes on video; checked frames → makes reliable, but ≥ 4 (likely 6) of 21 misses were real makes (swishes) → real ≈ 79–81% vs app 74%.
- Cause (reproduced in sim): ball leaves the top of the frame, reappears ≤ 1 frame above the rim, hidden by the net, first seen under it → (1) `BallTracker` one-frame track (no speed) blocked the ball below; (2) "seen below without entering" = MISS.
- Fixes: `BallTracker` – a track seen once doesn't block a confident detection elsewhere; `ShotDetector` "through the net, unseen" make rule (`ShotConfig.hiddenDropMaxSec` 1.5, `netExitZone` 0.5, `netExitDepth` 1.0). Tests added; 65 pass; replay 4/4. **Not verified on court data yet.**
- **Session recorder:** `shots/DetectionLog` (plain Java) + `VisionPipeline.RECORD_SESSIONS` – one CSV per session (new file after Reset or model switch) in `/sdcard/Android/data/com.benchwarmer/files/sessions/` (~3 MB / 20 min). Marker row per frame (`cls -1`, last column = camera moving), `#shot` comment lines = app's live verdicts. `ReplayTest` reads it (`#source=phone` header). HUD shows "REC file (n frames)". Installed and checked on the phone.
- adb isn't on PATH: use `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`.

**Next court session (developer):** tripod/still phone, press **Reset** at the start (fresh file + 0/0), **count your own makes/attempts** (or film with a second camera), afterwards: `adb pull /sdcard/Android/data/com.benchwarmer/files/sessions` → put the CSV in `test_videos/detections/` and add the true counts to `src/test/resources/replay_ground_truth.csv` (name = file name without .csv). Then Claude replays/tunes. Also, if possible, a clean camera-app video from the same spot (v3 training frames – screen recordings have overlays).

**▶ 2026-12-02 stop:** swish fix + recorder committed and pushed. Developer plans to run v2 training (01 → 02 → 03 below) on 2026-12-03 (and start v3). For 01, paste cells 5 (class mapping), 6 (counts table) and 9 (saved zip).

**Make/miss game plan v1 (2026-12-02) – SUPERSEDED by the 2026-12-05 plan below (kept for history)** – stay rule-based now; move towards a trained classifier only when the data exists.
1. **Now:** rules (`ShotDetector`) + fixes from real failures. Every court session: press Reset, **record (DetectionLog) AND note the true makes/attempts** (later: true result per shot, e.g. by a second camera or a quick note per miss). Each session ≈ 80 labelled shots. Pulled CSVs go to `test_videos/detections/` + `replay_ground_truth.csv` → replay regression set grows.
2. **v2 (next):** public data + `person` (for Phase 4 pose crops). Must not get worse on ball/rim than v1.
3. **v3 (own footage):** clean camera-app videos (no overlays) from the developer's court/angles, labelled semi-automatically. **Add a `ball_in_net` class** (ball inside the net, partly hidden) – fixes the main weakness (ball unseen in the net) inside the existing training pipeline. Needs app support: `ModelInfo` labels, `DetectionLog.classId`, `ShotDetector` (ball_in_net seen = strong make evidence). Labels needed: a few hundred frames of ball-in-net.
4. **Trajectory classifier (later, when ≥ 300 recorded + labelled shots):** small model on the recorded ball positions around the rim (from the CSVs) → make/miss; trained in Colab in minutes, tiny on the phone. Start as a second opinion only for shots the rules are unsure about; adopt it only if the replay shows it beats the rules.
5. **Not planned:** video classifier on rim crops (most data + most phone compute; not worth it on the Snapdragon 685 yet).

**Plan change 2026-12-05 (developer's "twist")** – three new goals: (A) a TRAINED make/miss decision, (B) MediaPipe pose that follows the shooter over time, (C) works with the camera on the SIDELINE and at the CENTER (not only behind-side), so the training data must cover those placements. Status: nothing trained yet (v2 not run, no recorded court session, 11-30 screen recording deleted) → first build the data capture, then train.
1. **Clean frames from the app (first; unlocks the most).** Save JPEGs of the raw analysis frame (no overlays) ≈ −1 s … +2 s around every attempt + ~1 fps in the background, into the session folder next to the CSV. Gives v3 training frames at the real resolution/angle, `ball_in_net` examples, and lets verdicts be checked without the trail hiding the ball. Bitmaps are reused by the pipeline → encode on the analysis thread or copy before handing to an executor; drop frames when busy. Measure FPS + heat + storage (~100–150 MB / 20 min, to verify).
2. **A true label per shot.** Tap on the MAKE/MISS banner flips the last verdict and writes `#label,<attemptTime>,MAKE|MISS` into the CSV (session totals can't train a per-shot model).
3. **Camera-position tag** (`sideline` / `center` / `behind`) chosen at Reset / in settings, written into the CSV header; replay accuracy is reported PER angle, never as one average.
4. **Classifier (A):** rules keep two jobs – detect the attempt and cut the window; a trained model decides MAKE/MISS from rim-relative features (ball x/y/velocity in rim widths over a fixed window around the rim, visibility gaps, time of first/last sighting above/below the rim, `ball_in_net`, camera tag). Stage 1 = tiny model whose weights live in a plain Java class (logistic regression / small tree ensemble / small MLP; trained in Colab with scikit-learn) → no new dependency, unit-testable, same code in app and replay. Stage 2 (only if stage 1 plateaus, esp. at the new angles): small CNN on a stack of rim crops (e.g. 8 frames × 64×64) run ONCE per attempt (cheap, unlike per-frame video models) via LiteRT (already a dependency). Rules stay as fallback. Test on whole HELD-OUT sessions/placements, not random shots (same-session shots leak).
5. **Pose follows the shooter (B)** – needs v2 (`person` class). Track the shooter's person box (several people may be on court → choose the person nearest the ball at release), smooth the crop with hysteresis, run MediaPipe in VIDEO mode on the crop, map landmarks back to frame coordinates. Heat: pose must be throttled (every 2nd–3rd frame, on the crop) or run only around shots; benchmark before calling it done (phone already hits SEVERE at ~15 FPS with pose off).
6. **v3 dataset (C):** own footage from sideline, center AND behind-side, from several spots and distances, 2+ lighting conditions/courts; detector classes ball, rim, person, ball_in_net. Classifier needs ≥ 150 labelled shots PER angle (≈ 80 shots per 20-min session; deliberately shoot some hard/far shots so misses aren't scarce). Mirror (flip) augmentation is valid.
7. **If the developer can't record much (2026-12-05):** public data covers the DETECTOR only (candidates, unverified, in `docs/datasets.md`; found no open amateur sideline/centre footage and no open per-shot make/miss + ball-track data). So the make/miss model's angle coverage comes from a **3D shot simulator** (extend `BallPathSim`: projectile + ring/backboard collisions + net, a virtual camera at sideline / centre / behind with random height, distance, detector dropout and noise → unlimited labelled trajectories; the rim-relative feature classifier trains on these), with the real recorded sessions + the 6 test videos (41 labelled shots) used only as the real test set. Needs ≥ ~40 real shots per angle to measure the sim-to-real gap (one 20-min session per placement).
- **Physical limits to expect:** from straight-on center, over-the-front-rim-and-off-the-back looks like a make in 2D; from the sideline, a ball in front of/behind the rim is ambiguous – depth isn't in the picture, so net cues (`ball_in_net`, net movement) matter most there. Set expectations per angle.
- **Current rules are tuned for behind-side** (`rimLineFraction`, "seen below without entering = miss", swish rule, ring+net box shape) → expect them to fail at new angles until replayed there.
- **Developer's answers 2026-12-05:** (1) "center" = camera at HALF COURT on the centre line, looking toward the shooter (shooter's back to the camera, rim far behind them). (2) "pose follows the user in time" = the skeleton is shown on the shooter ALL the time; observation: MediaPipe finds the shooter when he faces away from the camera but struggles when he faces the camera (cause not verified – measure pose success vs facing direction on the saved clean frames; do not assume).
- **Consequences of "center" (estimates, verify on the phone):** rim ≈ 12.4 m from the camera → at 640 px wide (~65–70° FOV) the ring is ≈ 18 px wide (≈ 9 px after the 320 letterbox) and the ball ≈ 10 px (≈ 5 px at 320; v1 training balls had median 14 px at 320, 23 % under 8 px) → the full-frame 320 detector will barely see the ball there. Plan: **ROI detection** – after the rim is locked, run the ball detector on a full-resolution crop around the rim (needs a higher analysis resolution option, e.g. 1280×720, and a cost/heat measurement); person/pose use a separate low-rate full-frame pass. Also the shooter blocks the ball at release, and the 2D depth ambiguity is worst here. Treat centre as the hardest placement: do behind-side + sideline first, centre after ROI detection works.
- **Pose follows the shooter, design:** YOLO `person` box (v2) → pick/track the shooter (nearest the ball at release, ID kept between frames) → pose on a tight crop around that box (the person fills the crop, so the pose model's own person-finder, which fails on small distant people, matters less) every 2nd–3rd frame on the GPU → hold/interpolate and smooth the last landmarks between runs (e.g. One-Euro filter) so the skeleton is drawn continuously and doesn't flicker; if pose fails keep the box and the last skeleton (fading) instead of dropping it. Measure: % of frames with a skeleton per facing direction/angle, ms and heat.

**2026-12-05 — capture upgrade built (plan items 1–3)** – 76 unit tests pass, replay 4/4; installed and checked on the phone while idle only (no shot happened).
- `camera/ClipSaver` + pure-Java `shots/ClipPlanner`: clean JPEGs (no overlays) into `session_X_frames/` next to `session_X.csv`; names `f<frame#>_clip.jpg` (every 2nd frame from ~1 s before an attempt until the shot is over) and `f<frame#>_bg.jpg` (~1 per second otherwise). Frames are copied into a pool of reused Bitmaps and encoded on a background thread (dropped when busy; counter shown in the HUD "PICS"). Idle measurement at 1280×960 with pose on: 12–14 FPS, ~30 ms per JPEG, 0 dropped, ~77 KB per picture. Per-shot clip cost (~40 pictures per shot) NOT measured yet; estimate ≈ 100 MB per 20 min at 640, ≈ 250 MB at 1280.
- **"Fix last" button:** tap = flip MAKE↔MISS of the latest shot (score corrected), long-press = "not a shot" (removed). Written as `#label,<attemptTime>,MAKE|MISS|NOSHOT` (last label per attempt time wins); `#shot,<attempt>,<result>,<verdict>,<reason>` is the app's own verdict. `ShotSession.flipLastShot/discardLastShot`.
- **Camera tag** (button `Cam`: behind → sideline → center, saved in SharedPreferences) is written into the CSV header (`camera=`); changing it starts a new session. `ReplayTest` prints it per file.
- **Resolution** (button `Res`: 640 / 1280 wide, via `CameraSession.setAnalysisWidth`): a change starts a new session; `BallTracker.Config.forFrameWidth` scales the pixel settings (in simulation the verdicts are the same with or without it – safeguard). Phone recordings carry `width=` in the header and `ReplayTest` uses it.
- Bottom row is now: YOLO, Pose, Cam, Res, Fix last, Reset. **Not verified on court:** the clip pre-roll/flush on a real shot, the Fix-last label line, and the FPS/heat cost during shots.

**2026-12-05 — shot simulator built (plan item 7)** – details, assumptions and first results in `docs/simulator.md`. 94 unit tests pass (2 skipped on purpose), replay 4/4.
- Test-source package `com.benchwarmer.sim` (not in the APK): 3D physics (gravity, drag, ring, board, net), pinhole camera at `behind` / `sideline` / `center` (center rendered at 1280 px), fake-detector model with every assumed number in `NoiseProfile`, `SimSession` writes sessions in the PHONE's CSV format (`DetectionLog`) + `#truth` lines. `shots/SessionEvaluator` replays any phone-format CSV through `ShotSession` and compares with the truth (real sessions: `#shot` verdicts corrected by `#label`).
- Checks: from half court at 640 px the ring ≈ 20.7 px and the ball ≈ 10 px (confirms the 18 / 10 estimate above); rim box size/shape matches the real test videos; ball box scaled ×1.3 to match the real ball/rim ratio (fitted to 4 videos only). Make rate by skill ≈ 66 / 57 / 46 %.
- **Results (1,200 shots per placement, ±2 %; simulation only – verify on real recordings; details in `docs/simulator.md`):** clean (no false balls): attempts found 95–97 %, verdict right of the found 91 %, right of all shots 86–88 % at behind / sideline / center – the placements differ little in the simulation (it lacks real-detector failures). With random false balls (3 % of frames, assumed rate) 12–16 % extra "attempts" appear (0 with the false balls off → caused by single-frame false balls above the rim; the rules need a persistence requirement). With a fixed false ball that never moves (e.g. a second ball lying still) attempts found drop to **2 %** (traced: the track stays on the fixed detection, the real ball is never picked up). Not investigated: close shots (< 3 m) found less often (77–86 %); 5–7 % of misses called makes at behind/sideline. An earlier "15 % double counts" claim was wrong (flawed measure) and is retracted.
- **Candidate fixes (2026-12-05, implemented but OFF by default, details in `docs/simulator.md`):** (A) `ShotConfig.minTrackHits` – an attempt needs the ball seen in ≥ N frames of its track (N = 2 is the compromise: extra attempts 194/147/197 → 8/2/5 per 1,200 shots, costs ≈ 1 point of attempts found; N = 3 costs 2–4); (B) `BallTracker.Config.staticSpotSec` = 2.5 – a ball-like detection that never moves is ignored (fixed-false-ball case: 2 % → 92–94 % attempts found, no change elsewhere). Real videos stay 4/4 with both on (`ReplayTest.replayRealVideos_withCandidateFixes`). Risks: A may lose the "ball leaves the frame top, shows one frame above the rim" shots; B loses the first moving frames of a ball held still > 2.5 s. **To switch on after a real session confirms the false-ball / close-shot findings.** 103 tests pass.
- **Evaluator limit on real sessions:** truth = the app's own `#shot` lines + the user's `#label` fixes, so missed attempts are invisible – the user's own total count is still needed.
- **Camera placements (also in `CameraPosition`):** `behind` = ON the court behind the shooter, 30–50° to the side of the basket–midcourt line, 7–11 m from the basket (NOT behind the baseline); `sideline` = on the sideline 6.5–8.5 m to the side; `center` = half court, ~12 m, `Res 1280`.
- **Next real session (cheap checks):** a second ball lying still in view for a few shots, some layups, long-press "Fix last" on non-shots, note any double count, keep your own totals. Keep the rules unchanged until then.
- Commands: `gradlew testDebugUnitTest --tests *SimRulesReportTest [-Dsim.sessions=N -Dsim.shots=M]`, `--tests *SimCalibrationReportTest`, `--tests *SimExportTest -Dsim.out=<folder>` (exports to git-ignored `ml/data/`).
- **Not done:** the make/miss classifier itself (features + Colab training + Java inference), calibration against real phone sessions, no rule changes yet (don't retune from simulation alone).

**2026-12-05 — first trained make/miss model (background only; plan item 4, stage 1)** – docs in `docs/makemiss_model.md`. 113 unit tests pass (3 skipped on purpose), replay 4/4.
- `shots/ShotFeatures` (46 rim-relative numbers per finished attempt, incl. the rules' verdict/reason and the camera tag), `shots/MakeMissModel` (60 small decision trees in plain Java; numbers in the generated `MakeMissModelData.java`), `ShotSession` attaches `ShotEvent.modelMakeProbability` and the recorder writes `,model=0.93` on the `#shot` line. **The app's verdict is still the rules'.**
- Trained on SIMULATED sessions only (`FeatureExportTest` → `ml/data/features.csv` (git-ignored) → `ml/scripts/train_makemiss.py`; needs scikit-learn, installed with pip on the dev PC). Simulated results: rules 89.5 % vs model 96.6 % (5-fold CV by session); leave-one-placement-out: model 94.3–97.7 % vs rules 86.9–92.6 %; fresh Java sessions 95.5–96.5 % vs 88.6–90.1 %. Real test videos: same counts as the truth (weak evidence: 38 shots). The Java model reproduces scikit-learn exactly (golden-example test).
- **Not proven on real courts.** Takes over only after real sessions (labels via "Fix last", ≥ ~150 shots per placement) show it beats the rules on whole sessions it never saw. The model judges only shots the rules noticed.

**2026-12-05 — following the shooter: plain-Java parts built (plan item B, not connected yet)** – docs in `docs/shooter_tracking.md`.
- `tracking/ShooterTracker` (picks the shooter among several people by "ball near me while slow", with hysteresis and a short hold), `tracking/CropPlanner` (3:4 crop around the shooter for the pose model, stable), `tracking/LandmarkSmoother` (One-Euro filter, hold 0.5 s, fade 0.7 s). The simulator now also emits person boxes (shooter walks between shots + 0–2 bystanders). Simulated: box on the true shooter in 98–99 % of frames alone, 80–97 % with bystanders (behind worst, 80–87 %). **Not connected to the camera/MediaPipe:** needs v2 (`person`) for live use; stock COCO also detects people for a first try. Next: `PoseEstimator` on the crop, map landmarks back, draw the smoothed skeleton, pose every 2nd–3rd frame, measure FPS/heat/skeleton coverage per facing direction on the phone.

**2026-12-05 — shooting screen redesigned (UI)** – installed and looked at on the phone; 6 new `ShotStatsTest` tests (assumes 135 total).
- Top-right **score card** (draws itself to fit its text): makes / attempts, percentage, "n in a row" from 3 makes, one dot per recent shot (last 10, green/red, newest bigger). Top-left **status chip**: FPS · camera placement · thermal state only when warm (tap = the old full benchmark text). Bottom: three big buttons **Fix last** (tap = flip, hold = not a shot; one-time tip toast), **End session** (summary dialog: headline, time, best streak, misses, shots per minute; "New session" / "Keep shooting"), **Settings** (dialog: camera position, picture size, detector, pose – each button cycles; the old six-button benchmark row is gone).
- Plain-Java support (tested): `ShotStats.recent/currentStreak/bestStreak`, `SessionSummary` text, `ShotSession.Snapshot` carries recent results, streaks, session time; `ShotSession.demo()` + intent extra `ui_demo` show made-up numbers for looking at the design (`adb shell am start -n com.benchwarmer/.MainActivity --ez ui_demo true`).
- Seen on the phone: with Pose on CPU every frame at 1280 px the phone hits SEVERE and ~7 FPS – the heaviest settings combination; defaults (pose off, 640) are unchanged. Not looked at yet: the summary dialog on the phone, light/dark themes, portrait.
- Ideas not built: history screen (Room), shot map, a warning when heavy settings are chosen.

**2026-12-05 — v2 detector result + shot map built (Phase 4, screens done, live positions blocked)** – docs in `docs/shot_map.md`. 167 unit tests pass.
- **v2 training result (test set, same 637 images):** ball mAP50 **0.679** / recall 0.650 (v1: 0.832 / 0.760) → **fails the "ball must not get worse" rule**; rim 0.989 (v1 0.994); person 0.965 / R 0.933. Cause not verified (guess: 20k person boxes crowd out the small ball in a 2.4M-parameter model). **Decision proposed (waiting for the developer's OK): keep v1 for ball/rim at full rate; use v2 (or stock COCO) only as a person detector a few times per second.** Optional later: retrain one model starting from v1 weights. `03_export` was running (INT8 calibration) when last seen.
- Shot map: `Homography`, `CourtModel` (FIBA / old FIBA trapezoid / NBA: key, arc, corner lines, zones; numbers from Wikipedia), `CourtCalibration` (4 key-corner taps → picture↔court; mirror resolved from the tap direction; text save), `ShotLocator` (feet before the jump), `ShotMapStats` (zones). UI: `ShotMapView/ShotMapActivity` (green circle = make, red cross = miss), `CalibrationView/CalibrationActivity` (frozen picture shown fitted, magnifier, drag markers, court-line overlay check, court type), Settings buttons "Calibrate court" and "Court type", "Shot map" button in the End-session dialog. `VisionPipeline` hooks: `ShooterTracker` on person boxes, `ShotLocator` per shot, frozen-frame snapshot; corrections update the map; `#shotpos` lines in the recording. Calibration is dropped when camera position or picture size changes.
- Simulated accuracy (`ShotMapAccuracyReportTest`): tap error 3 px → median 0.3 m, ~90 % right zone; 6 px → 0.5 m, ~85 %; 10 px → 0.6–1.1 m, 76–86 %. **Problem found:** with the camera on the court all four key corners fit in the picture in only ~50 % of set-ups (behind/sideline), 100 % at half court → needs more/other calibration landmarks (not built).
- Spots stay empty until a person detector runs (v1 has no person class). Tried on the phone: shot map with demo shots (looks right); calibration screen with the demo court picture (developer is testing it).

**2026-12-05 — v2 exported; two-detector set-up built** – `03_export` done: `MyDrive/BenchWarmer/models/ballrimperson_v2/yolo26n_{320,256}_ballrimperson_v2_int8.tflite` (INT8 test: 320 ball 0.677 / R 0.654, rim 0.988, person 0.962 / R 0.934; 256 ball 0.621, rim 0.978, person 0.956). Benchmarks in `docs/benchmarks.md`.
- `VisionPipeline`: the MAIN detector (every frame) now prefers v1 (`ballrim` without `ballrimperson`); a second `personDetector` (CPU) runs every 5th frame (~3 Hz) ONLY when needed (court calibration exists, pose on, or adb extra `persons`). It prefers v2 256, then v2 320, then stock COCO. Person boxes feed `ShooterTracker` / `ShotLocator` and are drawn (last boxes shown 0.6 s). With stock COCO every 4th frame the phone went 16.3 → 12.4 FPS (SEVERE thermal state in both runs) → use the 256-px v2 file (not measured on the phone yet).
- **Developer to do:** copy `yolo26n_256_ballrimperson_v2_int8.tflite` (and optionally the 320 one) from Drive into `android/app/src/main/assets/` (git-ignored) – safe now, because v1 stays the main detector. Then measure FPS/heat with `--ez persons true`.
- UI: Settings dialog reordered (camera, court calibration, court type first; benchmark switches last); new **Shot map** button in the bottom bar (the calibration buttons were hidden at the bottom of the scrolling Settings dialog).

**2026-12-05 — calibration with any visible landmarks** – `CourtCalibration.createFromLandmarks` (≥4 of 10 named floor landmarks, least squares, mirror fix, collinearity + outlier refusals), `Homography.fromPoints` takes N points, Calibrate screen has a "Mode" button (4 key corners / any landmarks) and "Can't see it". Simulation: usable calibrations 49 % → 71 % (behind) and 61 % (sideline), median error 0.2-0.4 m at 3-6 px taps (`LandmarkCalibrationTest`, `LandmarkVisibilityReportTest`). 173 tests pass. **Screen flow not tried on the phone yet** (not connected). Details in `docs/shot_map.md`.

**2026-12-05 — UI pass 2 + block note** – bottom button bar removed: small hamburger (top left) with Fix last / Not a shot / End session / Shot map / Calibrate / Block note / Settings; status chip moved to the bottom (FPS · camera · note); one small "Fix last" button stays bottom right (used often; hold = not a shot). Calibrate now shows the live camera with a round shutter button (user frames the court, takes the picture when ready; "Retake picture" on the calibration screen). Block note (menu) = free text saved in prefs and written as `#note,text` lines in each recording (`DetectionLog.note`). Seen on the phone: main screen only (adb taps are blocked, so menu / shutter / note dialog were not tapped through). 173 tests pass.

**2026-12-05 — button icons + app logo** – glass-style buttons (dark translucent fill, thin light outline, icon + text; `SmallAction` style), vector icons (`ic_*.xml`) on the menu button, Fix last, shutter, Cancel, calibration buttons and the dropdown items. App icon (adaptive, `ic_launcher_*.xml`): orange basketball with seams on navy, grey bench underneath (the BenchWarmer pun); separate single-colour `ic_launcher_monochrome` for themed icons. Checked on the phone: main screen, menu, shutter screen. The launcher icon itself was not looked at on the phone (a drawn preview was).

**2026-12-05 — 17-point pose model for shooter following (in progress)** – MediaPipe lite (~75-90 ms) is too slow for a live skeleton; plan = `yolo26n-pose` (Ultralytics, 17 COCO points + person box) on a crop around the shooter, crop re-centred every frame from the previous skeleton, forward prediction to hide delay. `ml/notebooks/06_export_pose.ipynb` run: `MyDrive/BenchWarmer/models/pose/yolo26n_{256,192}_pose_int8.tflite` (3.5 MB) + `yolo26n_256_pose_fp32.tflite`; input [1,3,S,S], output [1,56,N] (4 box + 1 score + 17x3 points), N = 1344 at 256 / 756 at 192; sanity check found the people in a sample picture. Built + tested (9 tests): `ml/PoseYoloParser` (decode, NMS, pixel or 0..1 coordinates), `ml/PoseConvert` (crop+letterbox → PoseResult with MediaPipe slots, so the smoother and overlay can be reused). **Not built yet:** `PoseYoloEstimator` (LiteRT on the crop), pipeline wiring + new Pose option, forward prediction, benchmark (ms, FPS, heat, skeleton coverage), INT8 vs FP32 accuracy check on the phone. Needs the model file in `android/app/src/main/assets/` (developer downloads from Drive).

**2026-12-05 (later) — 17-point pose wired in** – `PoseYoloEstimator` + `VisionPipeline`: new Pose options 7 (CPU) and 8 (GPU first) "17-point on the shooter": crop follows the pose model's own last box (0.6 s), else the person-detector's shooter box (1.5 s), else the whole picture; result converted to `PoseResult` (MediaPipe slots) and lightly smoothed (`LandmarkSmoother`, minCutoff 2.5); pose runs in parallel with the ball detector. Files with `_pose_` in assets/ are not offered as ball detectors. First phone numbers (throttled phone, nobody in view): ~66 ms per run, 10.6-11.3 FPS → **not faster than MediaPipe lite**; GPU gives nothing. Unmeasured: cool phone, 640 px, a person in view (skeleton coverage, crop following), 192-px file. No forward prediction yet. Benchmarks in `docs/benchmarks.md`.

**2026-12-06 — first real sessions labelled; centre-view rule** – full numbers in `docs/real_sessions_2026-12-05.md`, labels in `docs/real_session_labels_2026-12-05.csv`. Middle (centre) view: 107 counted, 6 not shots, rules right 68/101 (67 %), 29 of the 33 errors are fake MISSES, 25 of them from the verdicts "timeout" / "decided after waiting at the rim" (right 7 of 32). Side view: rules right 51/57 (89 %), 5 fake makes, 9 of 66 attempts were not shots. **Change:** `ShotConfig.lostBallNearRimIsMakeAtCentre` (on): at camera `center` those two verdicts count as MAKE (25 of 32 would be right); 185 tests pass; based on one session of one player → re-check. Park's ball-size check did not help (no separation). Trained model not better than rules at centre (61 % vs 67 %). Recordings now carry a `#setup` line; Block note + review tooling (`test_videos/review/check_shots.html`, git-ignored) exist. Open: why 14 % false attempts at the side (second ball?); ball detector for the centre view (ROI crops); middle video vs session-file timing was never resolved (judged from saved frames instead).

**2026-12-06 (later) — crop test + rim crop pass** – `ml/notebooks/07_roi_test.ipynb` on 279 clean centre-view frames (docs/roi_test_2026-12-06.md): ball found in flight frames 34 % (whole picture, = app live) vs **56 % (rim crop)**, on the shots the app got wrong 27 % vs **62 %**; before release 47 % vs **84 % with a shooter crop**. Built: `YoloDetector.detectCrop`, `VisionPipeline.addRoiBalls` (camera `center` only; every frame while a shot is in progress, else every 3rd; adds the balls found to the detections that go to the tracker and the recording; adb extra `--ez roi true` forces it for benchmarking), `ShotSession.liveRim()/phase()`. Cost on the phone: ~+50 ms per crop run (worst case every frame 8.1-8.8 FPS vs 12.8-14.4). 186 tests pass. **Not verified on court yet** (needs a new centre session: target ball seen in >= 56 % of flight frames, verdicts better than 68 %). Next ideas: shooter crop at release (attempt start), v3 detector retrain on the 2,300 clean frames, run the crop INSTEAD of the whole picture during flight to save time.

**2026-12-06 (evening) — dribble trainer step 1 built (Phase 5 started early; not yet run on the phone)** – spec `docs/superpowers/specs/2026-12-06-dribble-trainer-design.md`, plan `docs/superpowers/plans/2026-12-06-dribble-trainer-step1.md`. Built by subagents task by task with reviews: `dribble/DribbleCounter` (bounce = lowest point of the ball's path, live flag, rate; second-ball rules: follow gate, same-spot skip, everMoved, re-target, forgetPath; 13 simulated tests incl. dropout, pauses, a ball held still with a second ball), `dribble/DribbleRound` (3-2-1 countdown, 30/60 s round, 5 tests), `ml/DribblePipeline` (v1 ball detector on front-camera frames, counter, round, recorder `dribble_*.csv` with `camera=front` + `#bounce` lines, atomic start/stop, closed flag), `DribbleActivity` + `ui/DribbleOverlayView` (front camera, mirrored marker, count / timer / per second / LIVE light, text shrinks to fit portrait), `LaunchActivity` start screen (Shot tracker / Dribble trainer; now the launcher; `am start -n com.benchwarmer/.MainActivity` still opens the shot screen), `CameraSession.start(..., useFrontCamera)`, `DetectionLog.bounce`, `DribbleReplayReportTest` (reads `test_videos/dribble/dribble_*.csv`). Shot tracker untouched. Whole-branch review: safe to push. **Task 8 pending (needs the phone and the developer):** install, FPS on the front camera (pass: >= 12), three 30 s dribble trials vs the developer's own count (pass: within 10 %), light red within ~1 s after a drop; note that the replay report's "counted live" also counts bounces during the 3 s countdown. Known limits: rotation mid-round loses the round; 4-5 bounces per second at 12-14 FPS may be undercounted; start screen buttons are wide on landscape (maxWidth has no effect). Deferred minors: see the review ledger in git history of this entry (not stored).

**2026-12-06 (night) — start screen redesign + way back** – the start screen is now a branded page (logo, name, tagline, one card per mode with an icon, `ic_mode_shots` / `ic_mode_dribble`; separate portrait and `layout-land` layouts; cards capped at 420 dp). Switching modes: shot tracker ☰ menu has **Switch mode (start screen)**, the dribble screen has a **Home** button (ignored during COUNTDOWN / RUNNING with a toast), and Back on either screen goes to the start screen even when that screen was the task root (`LaunchActivity.openFrom` / `backGoesToStartScreen`). Cause of the report "can't switch": my adb tests had started the mode screens directly, so the app's task had no start screen below it. Looked at on the phone: start screen (landscape) and the dribble screen with Home (19 FPS); the shot-screen menu item and Back were not tapped through (adb input is blocked); portrait not looked at. 186+ tests pass.

**2026-12-07 — second real court session + dribble debugging**
- Developer's counts per the app: sideline 44/77, centre 36/50 (review CSVs `test_videos/review2/*_shots_to_check.csv`, being filled by hand). The "sideline" file was recorded with camera tag `behind` (tag forgotten).
- Dribble recordings: `dribble_20261207_191739.csv` = the 60 s round (14 FPS), `..._191851.csv` = the 30 s round (9 FPS, below the 12 FPS bar). Replay matches the live count exactly (22 and 12), so the counter does what it is given. Findings: the ball is detected in only 25-35 % of frames (the model was trained on small shot balls; here it is big and motion-blurred); ~250 detections of a FIXED false "ball" at hand level (median move 6 px vs ball width 77) make the tracker follow the wrong thing (the orange ring in the screen video sits on air / the jersey); the ball's lowest point is often at or below the bottom edge of the picture. Only ~39 / 18 separate low sightings exist in the two files. Real dribble counts from the developer still needed.
- **Built for retraining (counter rules untouched):** the dribble recorder now saves clean pictures (`dribble_X_frames/f<frame#>_bg.jpg`, ~3 per second while the countdown/round is on; `FramePacer` + `ClipSaver.saveBackground`) and logs weak ball detections (>= 0.15; the counter still only gets >= 0.30; `DribbleReplayReportTest` filters at 0.30). Next: record dribble rounds, label the frames, retrain the ball detector with front-camera dribble data (v3), then a static-false-ball filter.

**2026-12-07 (later) — wrist test + plan for 2026-12-08** – MediaPipe lite run offline (pip `mediapipe`, dev PC only) on the two dribble screen videos: wrist found 75-83 % of frames, ~46 / ~104 peaks (app: 12 / 22), but in a 1.5 s stretch only 2 of 4 real bounces were caught → wrist is at best a second opinion. The floor contact sits at the picture's bottom edge. Cloud inference rejected (hard constraint, latency, not the real problem). User's game idea (free mode, timed mode, falling-stars game mode with MediaPipe hands) noted for later. Plan: `docs/plan_2026-12-08.md` (record rounds 3 m away with own counts → check → label frames + retrain → counter changes). Also waiting for the developer's filled shot CSVs in `test_videos/review2/`.

**2026-12-08 — labelled 12-07 sessions debugged** – labels from the developer (`test_videos/review2/*_labelled.csv`, git-ignored; `RealLabels1207ReportTest` replays them; replay reproduces the live counts exactly: side 55/67 right, centre 36/50). Side (camera tag was wrongly `behind`): 78 attempts = 67 real + 11 NOT shots (7 of the 8 timeout ones come from a FIXED false ball ~337 px right of the rim, 1.4-2.6 rim widths above it, score ~0.42, intermittent over 385 s, plus dribbling / grabbing the ball); 9 fake makes (depth ambiguity: ball in front of/behind the rim) + 3 fake misses. Centre: 8 of 8 verdicts changed by `lostBallNearRimIsMakeAtCentre` were WRONG now that the crop pass finds the ball (36/50 with the rule, 44/50 without). **Changes (default):** centre rule OFF; `minTrackHits` = 2 (side false attempts 11 → 4, 1 real swish lost). Staticspot (2.5 s) did nothing here because the false ball is intermittent (needs a longer-memory rule, not built). Shadow make/miss model (sim-trained) was right 44/50 centre and 57/67 side vs rules 36 / 55 → real-data training next. 211 tests pass.

**2026-12-08 — make/miss training on real shots: no replacement** – `RealFeatureExportTest` (replay of all labelled sessions with an explicit camera, since the recordings' tags are unreliable) → `ml/data/features_real.csv` (265 real shots: side 125, centre 140) → `ml/scripts/train_makemiss_real.py`. Held-out whole sessions (n right / n), rules / sim model / real-only / sim+real: side 107 / 112 / 100 / 114 of 125, centre 108 / 101 / 66 / 97 of 140. Real-only is worse than the rules (too little, two different days); sim+real ≈ sim model; nothing beats rules AND sim model in both views → sim-trained model stays the shadow model, rules stay live, `MakeMissModelData` unchanged. **Found:** `minTrackHits` 2 loses 12 of 102 real shots in the 12-05 centre session (side: 0) → consider using it only when the camera is not `center`. Details in `docs/makemiss_model.md`.

**2026-12-08 (later) — real-data training result + centre exception** – 265 real labelled shots (side 125, centre 140), tested on whole held-out days: rules 85.6 % / 77.1 % (side / centre), sim model 89.6 % / 72.1 %, real-only 80.0 % / 47.1 %, sim+real 91.2 % / 69.3 % → nothing clearly better in both views, **no model replaced** (sim model stays shadow, rules live). Details `docs/makemiss_model.md`. Found: `minTrackHits` 2 dropped 12 of 102 real shots in the 12-05 centre session → new `ShotConfig.minTrackHitsAtCentre = 1`; the 2-frame check applies to sideline/behind only (`ShotDetector.setAtCentre`, set by `ShotSession.setCameraPosition`). Note: recorded camera tags were wrong in two side sessions (`center`, `behind`). 212 tests pass.

**2026-12-08 (evening) — rules + model combined (sideline/behind only)** – developer asked for the trained make/miss model to work WITH the rules. Out-of-sample check on the real labelled shots (sim model never saw them): side 125 shots, rules and model disagree 7 times, model right 6 (rules 1) → 112 vs 107 right; centre 151 shots, disagree 32, rules right 19 vs model 13 (confidence thresholds did not help either) → **new default `ShotConfig.modelDecidesOffCentre = true`: at sideline/behind the model's verdict (p >= 0.5) overrules the rules when they disagree (`ShotSession.modelRule`, reason "model overruled the rules (...)"); at the centre camera and with an unknown camera the rules decide.** 12-07 side replay: 55 → 57 of 66 right; centre unchanged. Caveat: the strategy was picked after seeing these shots (small n) → re-check on the next sessions; switch off with `modelDecidesOffCentre = false`. The detector v3 prep (own frames) was started by mistake and stopped; `ml/scripts/prep_v3_dataset.py` is untracked/unfinished. 215 tests pass.

**2026-12-08 (night) — shot detector v3 prepared (not trained)** – data + notebooks for fine-tuning ball/rim from v1 on our own frames; details, steps and pass criteria in `docs/shot_detector_v3.md`. `ml/scripts/prep_v3_dataset.py` pulled 2,000 selected frames from the phone (4 sessions of 12-05 + the two of 12-07), made pre-labels from the recordings and the centre rim crops (3,000 images; `ml/data/bw_own_v3.zip` and `bw_own_v3_review.zip`, 426 MB each, git-ignored). **Pre-labels are poor for the ball** (only 25-40 % of images have one; in a 24-picture sample none of ~10 visible balls had a correct label, both ball labels were false) → review needed; new notebooks `09_autolabel` (YOLO-World suggestions) and `10_train_shot_v3` (generators `make_09.py`, `make_10.py`; syntax-checked, NOT run). Developer next: upload the review zip to Drive, run 09, review in Roboflow/CVAT (start with the 12-07 val pictures), run 10, paste the tables.

**2026-12-13/14 — sideline fixes from the labelled 12-13 session** – 12-13 sideline (57 attempts, 51 real shots, correct tag): app right on 46/51 (rules alone 43/51), 6 not-a-shot attempts (3 turned into MAKES by the model overrule), 5 fake makes = rim bounce-outs. Replay of the 3 labelled sideline sessions (`RealLabels1213ReportTest`, writes `ml/data/diag_side.csv`): **Fix 1** `ShotConfig.modelMakeMaxRadial` 2.5: the model may turn a rules MISS into a MAKE only if the ball was measured within 2.5 rim widths of the ring (feature `min_radial`; the 4 non-shots had 10, the 3 real swishes 0.03 / 1.79 / 0.02; rests on 7 overrules) → non-shots counted as makes 4 → 0, real shots unchanged. **Fix 2** `ShotConfig.rimRattleBounces` 2: a sideline/behind MAKE with >= 2 vertical direction reversals near the rim (`n_bounces`, AUC 0.88 among 103 rules-makes, 16 fake) becomes MISS ("rattled on the rim, bounced out"); flags 12 shots = 9 fake + 3 real makes → real shots right 158 → 164 of 176 (12-05: 55 → 55, 12-07: 57 → 60, 12-13: 46 → 49), fake makes 16 → 7, real makes lost 3. Statistical, not proof (threshold chosen after looking at the data; 2D cannot see a front-rim bounce-out); centre camera untouched. `ShotFeatures.value(features, name)`; `ShotSession.modelRule` (new radius args) / `rattleRule`. Not done: discarding non-shots (real far misses look the same: min_radial 10 also for real airballs and swishes hidden by the net). 221 tests pass; installed on the phone.

**2026-12-13 — performance bar relaxed (developer's decision)** – the shot-tracking pass test no longer requires ≥ 15 FPS / no thermal "severe": new bar = ≥ 10 FPS end-to-end in shot mode, preview ≥ 24 FPS, a 20-minute session completes without crash or shutdown, "severe" accepted (hardware limit of the Redmi Note 13 4G: every real session so far ran at 11-14 FPS while throttled, and the accuracy numbers were measured at that speed). Pass bar for the SIDELINE view: verdicts ≥ 90 % right on real shots in ≥ 2 sessions of ~50 shots, attempts found ≥ 90 % of the developer's own counts (needs the own totals each session), false attempts ≤ ~5 % (now 10.5 %), non-shots counted as makes ≈ 0, fake makes ≤ ~8 %. Centre view is not part of the pass. Lazy/low-power shot mode stays a nice-to-have, not a gate.

**2026-12-13 (later) — real-throw check for the sideline/behind camera (architecture problem 1)** – new plain-Java `shots/ThrowCheck` (least-squares parabola of the ball height in rim widths on the measured points from the start of the attempt window to the first time the ball is below the ring after having been above it) + `ShotConfig.throwCheck` (on) and thresholds; `ShotSession.notAThrow` drops the attempt (not counted, not shown; `ShotSession.takeDropped()` → `#dropped,<attemptTime>,not a throw` in the recording via `DetectionLog.dropped`). Never for the centre camera or an unknown camera. Evidence (3 labelled sideline sessions, 191 matched attempts: 91 makes, 85 misses, 15 non-shots; `ml/data/throw_fit.csv` from `ThrowCheckDiagTest`): the gravity signal itself does NOT separate non-shots (a tossed/passed ball fits a parabola: 4 of 8 judgeable non-shots look like throws; real misses have median acceleration 3 rim-widths/s² vs makes 14, so acceleration cannot be a rule). Two rules separate them: (1) ball did not move (vertical range < 0.12 and horizontal < 0.15 rim widths over ≥ 4 points and ≥ 0.3 s): 5 non-shots (0.02-0.03) vs real moving throws ≥ 0.24; costs 2 real misses in 12-05 side that were a static false ball while the real flight wasn't tracked (right by luck); (2) rules verdict MISS with fewer than 4 measured points: 6 non-shots vs 0 of 78 real misses (min 5). Effect (replay, same rules otherwise): non-shots counted 15 → 5 of 177 labelled attempts (12-13: 6 → 2), real shots lost 1 → 3 (the 2 static ones), verdicts right of matched 164 → 162, fake makes 7 → 7, 0 non-shots counted as makes before and after. Simulator (sideline, 120 shots): identical with/without. Third-party videos as sideline camera: 4/4 with the check. **Found:** the 4 third-party videos have no camera tag so the sideline rules never ran on them; with ALL sideline defaults avishah3 reads 29/1 (expected 30/0): the rim-rattle rule turned a real make (34.5 s) into a miss (report-only test `replayRealVideos_asSidelineCameraWithAllSidelineDefaults_reportOnly`). 234 tests pass. Remaining 5 non-shots look like real throws (not separable).

**2026-12-13 — data routine (problem 4): session registry + scoreboard** – new committed `docs/sessions_registry.csv` (8 labelled sessions: 12-05 centre x4 + side, 12-07 side + centre, 12-13 sideline; replay camera overrides the sometimes wrong recorded tag; offsets; own totals column) and `docs/labels/<session>_labels.csv` (shot_no, truth, note). Tools `ml/scripts/make_review_sheet.py` (review sheet incl. video time and carried-over score offset; reproduces the 12-13 sheet exactly), `ingest_labels.py` (refuses a sheet that does not fit the recording / bad answers) and `sessions_lib.py`. `ScoreboardReportTest` (+ `SessionRegistry` helper) replays every registered session with the current defaults: per session/view real found/lost, non-shots counted, verdicts right for app vs rules alone vs sim model, fake makes/misses, attempts found when own totals exist; `-Dscore.cfg=field=value,...` and `-Dscore.only=...` compare settings without code edits (forwarded in `app/build.gradle.kts`). `RealFeatureExportTest` and `ThrowCheckDiagTest` now read the registry; the old `RealLabelsReportTest`, `RealLabels1207ReportTest`, `RealLabels1213ReportTest` were deleted after the scoreboard reproduced their numbers (12-13 sideline app 49/51, rules 43/51; 12-07 side 60/66 vs 55/66; 12-05 side 53/57 vs 50/57; 12-05 centre 67/101 found 101/102; 12-07 centre 44/50). Whole table now: side 162/174 right (93 %), centre 111/151 (74 %). `docs/session_workflow.md` has the step-by-step commands. Not carried over: the diag CSV `ml/data/diag_side.csv` of the old 12-13 test.

**2026-12-14 — depth hint (problem 3): tested, NOT usable, nothing shipped** – `DepthDiagTest` (report only) + `docs/depth_hint.md`. Ball width / rim width (in the rim plane 0.54, as the geometry predicts) was compared across 174 side + 151 centre labelled shots: for the shots the rules call MAKE (bounce-outs / front-rim misses vs real makes) every size feature has AUC 0.36-0.56 (no signal); only the 7 fake makes left in the app's verdicts are 33 % bigger at the apex (n = 7, best threshold below the always-MAKE baseline). Retrain test (real-only, 60 trees depth 3, whole-session hold-out): with 6 size features side 156/174, centre 115/151; without 157/174, 114/151. Conclusion: single-camera depth from ball size is not usable at ~20 px boxes; model and rules unchanged. Side finding: a real-only model (existing features) already scores 157/174 side, 114/151 centre in leave-session-out, as good as the shadow model at the side and better than it and the rules at the centre - candidate for a separate decision.

**2026-12-14 — make/miss model retrained on all 325 real shots, deployed as a SHADOW model** – rule and settings declared before looking at results (`train_makemiss_real.py` docstring): settings A (60 trees depth 3), B (100 trees depth 2), C (100 trees depth 4 lr 0.05) × {real, sim+real}, 3 seeds, whole-session hold-out; deploy the best mean of the two views' leave-one-session-out accuracy. Result (n right / 325 real shots, mean of 3 seeds): side 174 / centre 151: rules 148 / 111, live app 162 / 111, sim model 156 / 105, **chosen C sim+real 158.0 / 116.3** (spread of the six models' mean 81.4-83.9 %, noise-sized). Harsher train-other-day split: side 161/174 but **centre 104.3/151 < rules 111** (real-only models are at chance at the centre). Calibration good except the 0.7-0.9 bin (0.83 said, 0.70 real). **Verdicts, stats and UI unchanged** (scoreboard identical: app 273/325): `ShotEvent.modelRealProbability`, `MakeMissModelRealData.java` (generated), `,model2=p` on each `#shot` line (old files and readers unaffected, `sessions_lib.py` reads both), scoreboard column `real*` (IN-SAMPLE on the registered sessions - warning printed). **True test = the next labelled session** (real* vs app vs rules vs sim on unseen shots); adopt only if it beats the app and the centre numbers do not contradict. Details in `docs/makemiss_model.md`, how-to in `docs/session_workflow.md`. 237 tests pass (3 skipped); installed on the phone.

**2026-12-15 — dribble ball: colour finder (the detector misses the blurred ball)** – 2026-12-14 rounds at ~3 m (set-up right: whole ball path in view): YOLO finds the blurred ball in only 29 % of 597 saved pictures (23-36 % per round), the app counted 9 of the developer's real 95 dribbles (60 s round, 12 FPS; other rounds 45 / 2 / 10 / 7 counted, own counts not given). A colour blob (HSV orange) finds the ball in 93-94 % of the same pictures (Java port 93 %; boxes agree with YOLO's in 90 % where both exist; by eye ~85 % on-ball, ~8 % false blobs on skin, ~4 % missed). Built: `dribble/ColorBallFinder` (+ adaptive hue learned from confident YOLO balls), `ml/FrameSampler`, wired into `DribblePipeline` as a second source (counter gets it only when YOLO has no confident ball; recorded as class 3 `ballcolor`; `USE_COLOUR_FINDER` switch; HUD shows colour ms), `DribbleReplayReportTest` reads class 3 (prints "YOLO only" next to the replay). `DribbleCounter` unchanged. **Not verified:** the counter with colour input (no continuous recording exists; replay the next round), FPS cost (phone locked), other balls/courts. Retraining data prepared (`ml/scripts/prep_dribble_review.py` -> `ml/data/bw_dribble_v1_review.zip`, 370 pictures, 100 held-out val) with steps in `docs/dribble_detector_v1.md`; nothing trained. 248 tests pass; installed on the phone.

**2026-12-15 — 12-14 sideline session (first fair test): rim-rattle rule does not generalise** – labelled 83 shots (50 make / 32 miss / 1 not a shot), registered (`docs/labels/session_20261214_194311_labels.csv`; camera too close so the full trajectory was not in view; video starts ~1:48 into the recording, offset fitted from 15 score-card readings). Scoreboard row (nothing was trained on it): app 66/82 (80 %), rules alone 71/82 (87 %), sim model 70/82 (85 %), **shadow real model `real*` 76/82 (93 %)** (trained before this session = honest), fake makes 7 / fake misses 9. Cause of the app's drop: `rimRattleBounces` = 2 turned 7 real makes into misses (off: 71/82; the model-overrule rule changed nothing here). Right shots over the 4 labelled sideline sessions (of 256): rattle off 227, 2 → 228, 3 → 230, 4 → 228 → **`rimRattleBounces` default 3** (never worse than off in any session; chosen with hindsight, expect ~0 net gain; the 2-bounce choice was overfitted to 3 sessions). Shadow model: first honest test 76/82 vs app 71/82 (rattle off) but its leave-one-session-out side number was below the app (158 vs 162 of 174) → keep as shadow until one more session confirms. 248 tests pass.

**▶ STOPPED HERE (2026-11-20). Resume from this list.**
- All work committed and pushed (last: v2 notebooks + app support for ball/rim/person). App on the phone = roll-in/bank-shot version, still using model v1.
- **Next (developer, planned for 2026-11-21):** run in Colab, re-uploading each notebook (they changed): `01_dataset` (CPU) → `02_train` (T4, ~70 min, yolo26n only) → `03_export` (CPU). Paste: 01 class mapping + counts table (person should have thousands of boxes), 02 results table, 03 shapes + INT8 accuracy.
- **Then (Claude):** check v2 ball/rim accuracy ≥ v1 (v1 INT8 320: ball mAP50 0.821 / R 0.762, rim 0.994); copy `yolo26n_320_ballrimperson_v2_int8.tflite` into assets (copy-share-trash via Drive only with the developer's OK, or developer downloads); benchmark on the phone + `docs/benchmarks.md`; re-run `05_video_detections` with v2 and `ReplayTest` (must stay 4/4).
- **Still open (Phase 3):** real-court re-test of bank shots / roll-ins; confirm the "Hold the phone still" banner on the phone; lazy shot mode + 20-min heat test; measured accuracy on own court footage (tripod arriving).
- **Later (Phase 4):** pose on a zoomed crop around the v2 person box, for the shooter's feet.
- Housekeeping for the developer: empty Google Drive trash (temporary `tmp-share …` copies).
