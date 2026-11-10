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
| 1 | Edge-AI proof: stock YOLO nano + MediaPipe Pose on the phone, FPS/latency, pick model size | **Done** |
| 2 | Custom ball/rim detector: dataset + Colab training | Next |
| 3 | Shot tracker: ball tracking, make/miss logic, accuracy HUD | |
| 4 | Shot map: court calibration, homography, court view, storage | |
| 5 | Dribble trainer: targets, collisions, dribble check, scoring | |
| 6 | Polish: history, settings, thermal/battery testing | |

### Phase 1 results (2026-11-10)

The app runs YOLO (object detection) and MediaPipe Pose Landmarker lite on live camera frames,
draws boxes and the pose skeleton, and shows a benchmark readout (FPS, ms per model, active
accelerator, thermal status).

- **Model choice:** YOLO nano at **320×320, INT8**, on LiteRT (GPU+CPU). INT8 is ~40% faster than
  FP32; a 416 input is not affordable on this phone.
- **Pose:** lite model on the GPU, every 3rd frame, in parallel with YOLO.
- **Speed:** ~15 FPS end-to-end with both models while the phone is cool (YOLO ~55 ms,
  pose ~75 ms); camera alone runs at 30.5 FPS.
- **Heat:** in a 20-minute unplugged test the phone reached Android's "severe" thermal level after
  ~5 minutes and then held ~12 FPS (no crash). Later phases will therefore use mode-specific,
  "lazy" pipelines (only run the models a mode actually needs).

Full numbers: [`docs/benchmarks.md`](docs/benchmarks.md).

## Repository layout

| Folder | Contents |
|---|---|
| `android/` | Android Studio project (Java) |
| `android/app/src/main/java/com/benchwarmer/camera/` | CameraX setup, frame conversion, FPS counter |
| `android/app/src/main/java/com/benchwarmer/ml/` | YOLO detector (LiteRT), pose estimator (MediaPipe), pipeline, output parsing |
| `android/app/src/main/java/com/benchwarmer/ui/` | Overlay that draws boxes and the skeleton |
| `ml/` | Colab notebooks and scripts (model export now; ball/rim training in Phase 2) |
| `docs/` | Benchmark results and raw test logs |

Datasets and model weights are stored in Google Drive and are not committed.
The YOLO `.tflite` files used for benchmarking are git-ignored.

## Build and run

1. Export the stock YOLO models with `ml/notebooks/00_export_stock_yolo.ipynb` in Google Colab
   (CPU runtime is enough), then copy the `.tflite` files into `android/app/src/main/assets/`.
   The pose model (`pose_landmarker_lite.task`) is already included.
2. Open `android/` in Android Studio and run on a phone, or from the command line (Windows):
   ```
   set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
   android\gradlew.bat assembleDebug testDebugUnitTest installDebug
   ```
3. The **Switch YOLO** and **Switch pose** buttons cycle through models and accelerators for
   benchmarking. Logs are written to logcat under the tag `Bench`.

## Licence note

Ultralytics YOLO is AGPL-3.0, which is fine for this personal/open-source learning project.
A commercial version would need a different licence or model.
