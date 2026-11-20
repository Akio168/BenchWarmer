# BenchWarmer

On-device basketball training app for Android. All computer vision runs locally on the phone (no server):

- **Shot tracker**: live make/miss detection and accuracy
- **Shot map**: half-court chart of where each shot was taken
- **Dribble trainer**: touch on-screen targets while keeping the dribble alive

Target device: Redmi Note 13 4G (Snapdragon 685, Adreno 610).

## Status

| Phase | What | Status |
|---|---|---|
| 0 | Setup: Android project, CameraX preview on the phone | Done |
| 1 | Edge-AI proof: stock YOLO nano + MediaPipe Pose on the phone, FPS/latency, pick model size | Done |
| 2 | Custom ball/rim detector: dataset + Colab training | **v1 done** (own court footage → v2 still open) |
| 3 | Shot tracker: ball tracking, make/miss logic, live accuracy HUD | **In progress** – works live; lazy mode + own-footage accuracy open |
| 4 | Shot map: court calibration, homography, court view, storage | |
| 5 | Dribble trainer: targets, collisions, dribble check, scoring | |
| 6 | Polish: history, settings, thermal/battery testing | |

### Phase 3 – shot tracker (in progress)

Point the phone (landscape, ideally on a tripod) at the hoop. The app locks onto the rim, follows
the ball and counts makes and misses live.

- **On screen:** makes / attempts / % (top-right), a green **MAKE!** or red **MISS** banner after
  each shot, the locked rim (yellow box) and the ball's recent path (orange trail). **Reset score**
  starts a new session; tap the info box for benchmark details.
- **How it decides:** an attempt starts when the ball rises above the rim. A make = the ball is seen
  entering the ring from above (moving down) and then drops below it under the rim or disappears
  into the net. A ball that comes down beside the rim, rolls off, or never resolves is a miss.
  Only the ball and rim are used – pose is off in shot mode (faster and cooler).
- **Rim bounces and bank shots:** a ball that bounces or rattles on the rim and then drops in
  slowly counts as a make if it was last seen at ring height in the middle of the rim and fell
  under the middle ("rolled in"); rolling off the front/back edge stays a miss. Long rattles get
  extra time (up to 4 s). After a backboard bounce the tracker picks the ball up again near where
  it was last seen.
- **Tracking:** a Kalman filter per axis predicts the ball through missed detections (and
  re-acquires it after bounces); the rim box is median-smoothed, locked, and re-locked if the
  camera moves.
- **Shaky camera:** motion compensation measures how far the picture shifted (from the rim) and
  judges the ball relative to the rim. If the gyroscope reports big movement, counting pauses
  with a "Hold the phone still" banner.
- **Results so far:**
  - Replay of real third-party test videos (fixed camera): **4/4 videos exactly right**
    (1/1, 2/2, 3/2 and 30/0 makes/misses), checked automatically by a unit test.
  - Live, handheld, filming a test video on a monitor: 30/30 attempts found, 26/30 makes
    (20/30 before motion compensation).
  - First real-court test (handheld, no tripod yet): simple shots counted well; bank shots and
    rim-bounce-then-in shots were often missed → roll-in / bank-shot handling added
    (simulated tests pass; real-court re-test pending).
  - ~13–17 FPS with YOLO only.
- **Open:** real-court re-test of bank shots and roll-ins, "lazy" mode for heat (slow down when no
  ball is in view), measured accuracy on the developer's own court footage (tripod).

### Phase 2 – custom detector (v1)

- Dataset: 8,798 public images from Roboflow Universe, merged to two classes `ball` and `rim`
  (credits and licences in [`docs/datasets.md`](docs/datasets.md)).
- Model: **yolo26n, 320×320, INT8** (chosen over yolo11n on ball accuracy). Test set after INT8:
  ball mAP50 0.82 (finds ~76% of balls), rim 0.99.
- On the phone: ~51–58 ms per frame (14–17 FPS alone). A 256×256 version is ~40% faster but finds
  fewer small balls (67%).
- Next (v2): add frames from the developer's own court, labelled semi-automatically.

### Phase 1 – edge-AI proof (2026-11-10)

- **Model size:** YOLO nano at **320×320, INT8** on LiteRT (GPU+CPU). INT8 is ~40% faster than FP32;
  416 input is not affordable on this phone. GPU-only does not compile on the Adreno 610.
- **Pose:** MediaPipe Pose Landmarker lite on the GPU works for people close to the camera, but not
  for a small, distant player – the shot map (Phase 4) will need another approach for the feet.
- **Heat:** in a 20-minute unplugged test the phone reached Android's "severe" thermal level after
  ~5 minutes and held ~12 FPS (no crash) → later modes run only the models they need.

Full numbers: [`docs/benchmarks.md`](docs/benchmarks.md).

## Repository layout

| Folder | Contents |
|---|---|
| `android/` | Android Studio project (Java) |
| `android/app/src/main/java/com/benchwarmer/camera/` | CameraX setup, frame conversion, FPS counter, gyroscope monitor |
| `android/app/src/main/java/com/benchwarmer/ml/` | YOLO detector (LiteRT), pose estimator (MediaPipe), pipeline, output parsing |
| `android/app/src/main/java/com/benchwarmer/tracking/` | Ball tracker (Kalman), rim tracker (lock, re-lock, camera offset), shake detector |
| `android/app/src/main/java/com/benchwarmer/shots/` | Make/miss state machine, thresholds, score, `ShotSession` |
| `android/app/src/main/java/com/benchwarmer/ui/` | Overlay: score, MAKE!/MISS, rim, ball trail, boxes, skeleton |
| `ml/notebooks/` | Colab notebooks: `00` stock export, `01` dataset, `02` train, `03` export, `05` detections on test videos |
| `ml/scripts/nbgen/` | Python scripts that generate the notebooks (edit these, then regenerate) |
| `docs/` | Benchmarks, dataset credits, raw test logs |

Datasets, model weights and test videos are not committed (Google Drive / git-ignored).
Tracking and shot logic are plain Java with unit tests (`android/app/src/test/`).

## Build and run

1. Get the detector: run `ml/notebooks/01_dataset`, `02_train` and `03_export` in Google Colab
   (training needs a T4 GPU), then copy `yolo26n_320_ballrim_v1_int8.tflite` into
   `android/app/src/main/assets/`. The pose model (`pose_landmarker_lite.task`) is already included.
2. Open `android/` in Android Studio and run on a phone, or from the command line (Windows):
   ```
   set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
   android\gradlew.bat assembleDebug testDebugUnitTest installDebug
   ```
3. Hold the phone sideways (the app runs in landscape) with the rim and shooter in view.
   **Switch YOLO** / **Switch pose** cycle models and accelerators for benchmarking; logs use the
   logcat tag `Bench` (each shot is logged as `Shot: MAKE/MISS …`).
4. Optional replay test on real videos: run `ml/notebooks/05_video_detections` in Colab, copy the
   CSVs to `test_videos/detections/`, then run the unit tests (`ReplayTest` skips if they're absent).

## Licence note

Ultralytics YOLO is AGPL-3.0, which is fine for this personal/open-source learning project.
A commercial version would need a different licence or model. Public datasets are credited in
[`docs/datasets.md`](docs/datasets.md).
