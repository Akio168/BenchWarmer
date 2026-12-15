# BenchWarmer

On-device basketball training app for Android. All computer vision runs locally on the phone (no server, no network needed):

- **Shot tracker**: live make / miss detection and accuracy
- **Shot map**: top-down half-court chart of where each shot was taken, with zone statistics
- **Dribble trainer**: counts your dribbles in a timed round with a front-camera view (step 1; hand targets come next)

Target device: Redmi Note 13 4G (Snapdragon 685, Adreno 610). Java only. A learning project: the code comments explain the Java / Android parts.

## Status (2026-12-06)

| Phase | What | Status |
|---|---|---|
| 0-1 | Setup, edge-AI proof (YOLO nano + MediaPipe on the phone) | Done |
| 2 | Ball / rim detector (own YOLO, trained in Colab) | v1 done and in use; v2 (adds `person`) is used only for finding people; retraining on own court frames is next |
| 3 | Shot tracker | **Works live.** Measured on two real court sessions (below). Centre-camera ball visibility is the weak spot |
| 4 | Shot map | Screens, court calibration and shot positions built; positions are recorded in real sessions; map accuracy on a real court not measured yet |
| 5 | Dribble trainer | **Step 1 built** (counter, start screen); phone trials pending |
| 6 | Polish (history, settings, heat) | Partly: new UI, icons, block notes; no history screen yet |

### Real court results (2026-12-05, labelled by hand: `docs/real_sessions_2026-12-05.md`)

| camera | counted | not real shots | rules right | right after "Fix last" taps |
|---|---|---|---|---|
| centre (half court) | 107 | 5 | 68 % of 102 | 84 % |
| sideline | 66 | 7 | 88 % of 59 | 92 % |

At the centre camera the ball is tiny and often hidden; most errors were "ball lost near the rim, counted as a miss".
Since then: centre rule (ball lost near the rim counts as a make) and a second, native-resolution look at the ball around the rim
(offline test: ball found in 56 % instead of 34 % of the flight frames). Both still need a new court session to be confirmed.

## Using the app

The app opens on a **start screen** with a card for each mode: **Shot tracker** or **Dribble trainer**.
To switch mode later: in the shot tracker use **☰ → Switch mode**, in the dribble trainer tap **Home** (top right; not while a round is running). Back also returns to the start screen.

### Shot tracker
Put the phone on a tripod (landscape) so the rim and the shooter are in view. Top-right: makes / attempts, percentage, streak and the last shots.
A green MAKE! or red MISS banner shows each verdict; the yellow box is the locked rim, the orange line the ball's path.
- **Fix last** (bottom right): tap = flip make / miss of the last shot, hold = "that was not a shot". Corrections are saved with the recording.
- **☰ menu** (top left): Fix last, not a shot, End session (summary), Shot map, Calibrate court, Block note, Settings.
- **Settings**: camera position (behind / sideline / centre; saved in the recording and used by the rules), picture size (640 / 1280), court calibration and court type (FIBA / old FIBA / NBA), detector and pose switches for benchmarking.
- **Calibrate court**: frame the court, press the round camera button, tap four key corners (or any landmarks you can see) on the frozen picture, check that the green lines sit on the real court lines.
- **Block note**: free text saved in the recording ("centre 20 min, bank shots").
- **Recordings**: every session writes `session_*.csv` (all detections, the app's verdicts, your corrections) and a `_frames` folder of clean pictures to `/sdcard/Android/data/com.benchwarmer/files/sessions/`. Pull with `adb pull`.

### Dribble trainer (three modes)
Lean the phone about 2-3 m in front of you, screen towards you (front camera, mirrored). The start row has three modes:
- **Timed**: tap **30 s** or **60 s**: 3-2-1 countdown, then the count, dribbles per second and a green / red LIVE light.
- **Free**: no timer; the count runs until you tap **End**.
- **Game**: a 60 s round with falling stars. Both hands are tracked (MediaPipe pose on the wrists), and a star caught with **either hand** scores 10 points. Stars only count while your dribble is live (green LIVE light); a star caught while the dribble is dead is removed without points and the screen says "keep dribbling". The speed goes up and a new level starts every 15 s. Your best Game score is kept on the phone.

Recordings go to the same folder as `dribble_*.csv` (the Game rounds also write `#hands` and `#star` lines), with clean pictures (about 3 per second) in `dribble_*_frames/` for later labelling and detector training. The dribble counter passed its first live test (60 s round within 5 % of the own count, 13-16 FPS). Game mode, the Free and Game layouts, pose speed and heat are not measured yet (see `docs/benchmarks.md`, "2026-12-16 - dribble game").

## How it works

- **Detectors** (YOLO nano, INT8, LiteRT): v1 finds the ball and rim every frame (about 13-16 FPS alone). A second model (v2, 256 px) finds people about 3 times a second, only when needed (court calibration or pose on).
  With the camera at the centre, a second pass on a native-resolution crop around the rim looks for the ball again.
- **Tracking and rules** (plain Java, unit-tested): Kalman ball tracker, locked rim with camera-shake compensation, a state machine for attempt / make / miss (rolled-in, bank shots, swishes hidden by the net).
  A trained make / miss model (from simulation) runs in the background only; the rules decide.
- **Shot map:** homography from the tapped landmarks, the shooter's feet before the jump, zones (paint, mid-range, 3-pt, corners).
- **Pose** (optional, experimental): MediaPipe lite, or a 17-point YOLO pose model on a crop around the shooter. Both are about 65-90 ms per run on this phone, so pose is off by default.
- **Simulator:** a 3D shot simulator (`src/test/.../sim`) with virtual cameras at behind / sideline / centre, used to test the rules and to train the make / miss model.
- Heat: the phone reaches Android's "severe" thermal level within minutes of heavy use; benchmarks are in [`docs/benchmarks.md`](docs/benchmarks.md).

## Repository layout

| Folder | Contents |
|---|---|
| `android/app/src/main/java/com/benchwarmer/camera/` | CameraX (back or front camera), frame conversion, FPS counter, gyroscope monitor, clean-picture saver |
| `.../ml/` | YOLO detector (LiteRT), pose estimators, `VisionPipeline` (shot tracker), `DribblePipeline` |
| `.../tracking/` | Ball tracker, rim tracker, shake detector, shooter tracker, crop planner, landmark smoother |
| `.../shots/` | Rules, score, session recorder, make / miss model, court model, calibration, homography, shot positions |
| `.../dribble/` | Dribble counter and round (plain Java) |
| `.../ui/` | Overlays (shot screen, dribble screen), shot map view, calibration view |
| `ml/notebooks/`, `ml/scripts/nbgen/` | Colab notebooks 00-07 (stock export, dataset, train, export, test-video detections, pose export, crop test) and the scripts that generate them |
| `docs/` | Benchmarks, real-session analysis, simulator, shot map, make / miss model, specs and plans (`docs/superpowers/`) |

Datasets, model weights, recordings and test videos are not committed (Google Drive / git-ignored). `CLAUDE.md` is the project brief and the detailed progress log.

## Build and run

1. Get the detector: run `ml/notebooks/01_dataset`, `02_train` and `03_export` in Google Colab (training needs a T4 GPU) and copy `yolo26n_320_ballrim_v1_int8.tflite` into `android/app/src/main/assets/`.
   Optional: `yolo26n_256_ballrimperson_v2_int8.tflite` (people, for the shot map) and `yolo26n_256_pose_int8.tflite` (17-point pose, notebook `06`). The MediaPipe pose model is already included.
2. Open `android/` in Android Studio, or from the command line (Windows, run inside `android/`):
   ```
   set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
   gradlew.bat assembleDebug testDebugUnitTest installDebug
   ```
3. Replays and reports: pull the session files, put them in `test_videos/` and run the report tests (e.g. `ReplayTest`, `RealLabelsReportTest`, `DribbleReplayReportTest`); they skip when their files are absent.
   Benchmark helpers: `adb shell am start -n com.benchwarmer/.MainActivity --ei pose N --ez roi true` (logcat tag `Bench`).

## Licence note

Ultralytics YOLO is AGPL-3.0, which is fine for this personal / open-source learning project. A commercial version would need a different licence or model.
Public datasets are credited in [`docs/datasets.md`](docs/datasets.md).
