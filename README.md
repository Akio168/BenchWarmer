<div align="center">

# 🏀 BenchWarmer

**An on-device AI basketball trainer for Android.**
Shot tracking, shot maps and a dribble game: the phone's camera watches you, a computer-vision model runs **locally on the phone**, and nothing ever leaves the device.

[![License: MIT](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE)
![Platform](https://img.shields.io/badge/platform-Android%208%2B-3DDC84?logo=android&logoColor=white)
![Language](https://img.shields.io/badge/app-Java-orange?logo=openjdk&logoColor=white)
![Inference](https://img.shields.io/badge/inference-100%25%20on--device-blue)
![Models](https://img.shields.io/badge/models-YOLO26n%20INT8%20%C2%B7%20MediaPipe%20Pose-purple)
![Tests](https://img.shields.io/badge/unit%20tests-282-brightgreen)

[Features](#-features) · [Status](#-status-and-measured-results) · [Architecture](#-architecture) · [Getting started](#-getting-started) · [Evaluation](#-how-it-is-evaluated) · [Roadmap](#-roadmap) · [License](#-license-and-third-party-notices)

</div>

---

## ✨ Features

| | Mode | What it does |
|---|---|---|
| 🎯 | **Shot tracker** | Detects every shot attempt and decides **make or miss** in real time, with a live score card (makes / attempts, %, streak, last shots). Works from a **sideline**, **behind** or **centre (half-court)** camera. |
| 🗺️ | **Shot map** | Calibrate the court once (tap known floor points), then every shot is placed on a top-down half court (FIBA / NBA) with per-zone percentages. |
| ⛹️ | **Dribble trainer** | Counts your dribbles with the front camera in three modes: **Timed** (30 / 60 s), **Free** (no timer) and **Game**, a 60 s round where falling stars are caught with either hand while the dribble stays live. |

Built for a **mid-range phone** (Redmi Note 13 4G, Snapdragon 685): every model and pipeline choice was benchmarked on that device, and everything runs offline.

---

## 📊 Status and measured results

> Numbers come from labelled real sessions replayed through the app's own code (see [How it is evaluated](#-how-it-is-evaluated)). One player, one court: treat them as a development benchmark, not a guarantee.

| Area | State | Evidence |
|---|---|---|
| Ball + rim detector | ✅ in the app | YOLO26n INT8 320 px: ball mAP50 ≈ 0.82, rim ≈ 0.99 on a public test set |
| Shot tracker, sideline / behind camera | ✅ works live | **≈ 90 %** of 256 real shots called correctly (4 labelled sessions); newest session 87 % (71 / 82) |
| Shot tracker, centre camera | 🟡 works, weaker | ≈ 74 % of 151 real shots: the ball is tiny and often hidden at half-court |
| Shot map | 🟡 built, positions work | calibration from any visible floor landmarks; accuracy not yet measured on a real court |
| Dribble counter | ✅ passed its live test | 106 counted vs 112 real in a 60 s round (−5.4 %) at 13–16 FPS |
| Dribble game (Free + Star game) | 🟡 built and unit-tested | **not yet verified on the phone** (layout, feel, FPS, heat) |
| Performance | 🟡 hardware-limited | 11–16 FPS; the phone reaches Android's "severe" thermal state in a long session (accepted, see [Roadmap](#-roadmap)) |

<details>
<summary><b>Per-camera detail of the shot tracker</b></summary>

| Camera | Real shots | Rules alone | **Shipped decision** | Notes |
|---|---|---|---|---|
| Sideline / behind (4 sessions) | 256 | 86 % | **90 %** | a trained model overrules the rules on disagreement; rim-bounce guard; non-shots dropped |
| Centre (4 sessions) | 151 | 74 % | **74 %** | rules decide alone; a crop pass looks again at the ball around the hoop |

Known limits: from one camera a ball in front of or behind the rim looks like a make (depth is not in the picture), and rim bounce-outs are the main source of fake makes.
</details>

---

## 🧠 Architecture

### System overview

```mermaid
flowchart TB
    subgraph PHONE["Android phone - 100 % on-device, no network"]
        CAM["CameraX ImageAnalysis<br/>YUV frames, KEEP_ONLY_LATEST"] --> MODE{"Screen"}

        MODE -->|Shot tracker| VP["VisionPipeline<br/>(analysis thread)"]
        MODE -->|Dribble trainer| DP["DribblePipeline<br/>(analysis thread)"]

        VP --> YOLOS["YOLO26n INT8<br/>ball + rim<br/>(LiteRT)"]
        VP --> ROI["Rim-crop pass<br/>(centre camera only)"]
        VP --> PERSON["Person detector<br/>~3 Hz, only when needed"]
        YOLOS --> SS["ShotSession<br/>plain Java"]
        ROI --> SS
        PERSON --> LOC["ShotLocator<br/>feet position"]
        SS --> UI1["Score card + overlay"]
        SS --> MAP["Shot map"]
        LOC --> MAP
        SS --> REC1[("Session recorder<br/>CSV + clean JPEGs")]

        DP --> YOLOD["YOLO26n INT8<br/>dribble-tuned ball detector"]
        DP --> COL["ColorBallFinder<br/>HSV fallback, ~5 ms"]
        YOLOD --> DC["DribbleCounter"]
        COL --> DC
        DP -->|Game mode only| POSE["MediaPipe Pose lite<br/>own thread, every 2nd frame"]
        POSE --> HT["HandTracker"]
        DC --> SG["StarGame"]
        HT --> SG
        DC --> UI2["Dribble overlay"]
        SG --> UI2
        DP --> REC2[("Dribble recorder")]
    end

    REC1 -.->|adb pull| PC["PC: replay, labelling,<br/>scoreboard, training data"]
    REC2 -.->|adb pull| PC
    PC -.->|Colab T4: train + INT8 export| MODELS[".tflite models<br/>copied into assets/"]
    MODELS -.-> PHONE
```

### Design principles

1. **Core logic is plain Java with no Android imports** (`shots/`, `tracking/`, `dribble/`): trackers, rules, game, models and calibration are unit-tested on the PC and replayed on recorded sessions with the *same* code the phone runs.
2. **Record everything, replay offline.** Every session writes a CSV of per-frame detections plus the app's verdicts and clean frames, so any failure can be reproduced on a laptop and every rule change can be scored against all past sessions.
3. **Evidence before rules.** A rule or model only ships when it helps on whole sessions it was not tuned on. Several ideas were measured and **rejected** (ball-size depth cue, real-only trained model, cloud inference), see [`docs/`](docs).
4. **Never block the UI thread;** inference runs on background executors, and the analysis thread never waits for the pose thread.

<details>
<summary><b>🎯 Shot tracker: from pixels to a verdict</b></summary>

```mermaid
flowchart LR
    D["Detections<br/>ball, rim"] --> RT["RimTracker<br/>median lock +<br/>camera-shake offset"]
    D --> BT["BallTracker<br/>Kalman filter, gating,<br/>coasting, re-acquire"]
    RT --> SD
    BT --> SD["ShotDetector<br/>state machine"]
    SD --> V1["Rules verdict"]
    V1 --> M["Make/miss model<br/>60 small trees (Java)"]
    M --> G["Guards:<br/>ring-distance, rim-bounce,<br/>real-throw check"]
    G --> OUT["ShotEvent<br/>MAKE / MISS / dropped"]
```

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> IN_FLIGHT: ball rises above the rim line
    IN_FLIGHT --> IN_RIM: ball seen at the ring, moving down
    IN_FLIGHT --> COOLDOWN: miss, airball or timeout
    IN_RIM --> COOLDOWN: dropped through or rolled off
    COOLDOWN --> IDLE: ball leaves or a new shot starts
```

* **Attempt start.** The ball must rise above the rim line and be seen in at least 2 frames (1 at the centre camera, where the ball is tiny).
* **Rim as reference.** The rim box (ring + net) is locked by a running median; camera shake is compensated with an offset, and counting pauses while the phone is moving (gyroscope).
* **Interpolated crossings.** At ~15 FPS a falling ball moves ~40 px per frame (more than the rim is tall), so entering and leaving the ring are judged by interpolating between *seen* points, never predicted ones.
* **Make/miss decision stack:** rules decide first → on sideline / behind cameras a small decision-tree model (46 rim-relative features, plain Java) overrules them when they disagree, but only if the ball was measured near the ring → a rim-bounce rule and a real-throw check remove common failure modes. At the centre camera the rules decide alone.
* **Centre camera:** the ball is ~10 px; a second pass runs the detector on a native-resolution crop around the hoop (ball found in 56 % of flight frames instead of 34 %).
</details>

<details>
<summary><b>🗺️ Shot map: calibration and shooter position</b></summary>

* `CourtCalibration` fits a **homography** (picture → court metres) from ≥ 4 tapped floor landmarks (key corners, free-throw line, arc points…) by least squares, with mirror detection and refusal of degenerate inputs.
* `CourtModel` knows FIBA, old FIBA and NBA lines and zones (paint, mid-range, three-point, corners).
* `ShotLocator` takes the shooter's feet from a person detector box (and pose ankles when available) *before the jump*, projects them through the homography, and `ShotMapStats` aggregates per zone.
* In simulation, a tap error of 3 px gives a median position error of 0.3 m and ~90 % of shots in the right zone.
</details>

<details>
<summary><b>⛹️ Dribble trainer: counter and Star game</b></summary>

```mermaid
flowchart LR
    F["Front-camera frame"] --> Y["YOLO ball (score ≥ 0.30)"]
    F --> C["Colour finder<br/>(only when YOLO has no ball)"]
    Y --> DC["DribbleCounter<br/>bounce = lowest point of the ball path<br/>live = bounce within ~2 intervals"]
    C --> DC
    DC -->|bounce times| R["DribbleRound<br/>Timed / Free state"]
    DC -->|live flag| SG
    F -->|Game mode, every 2nd frame| P["MediaPipe Pose<br/>(own thread)"]
    P --> HT["HandTracker<br/>smoothing, mirror,<br/>0.1 s prediction, 0.3 s hold"]
    HT --> SG["StarGame<br/>stars, catches, levels"]
```

* **Counter.** A bounce is the lowest point of the ball's vertical path, confirmed once it rises; gaps in detection are tolerated, a second ball lying still is ignored.
* **Why a colour fallback and a tuned detector.** The stock detector found the *blurred* ball in only ~29 % of frames. A detector fine-tuned on blurred dribble frames lifted the count from 9 of 95 dribbles (old detector) to 106 of 112 (tuned detector, a different round); an HSV colour blob is kept as a second source.
* **Star game.** 60 s, stars fall in the *visible* part of the camera picture, either hand catches (wrist circle touching the star), **10 points per star only while the dribble is live**, difficulty rises every 15 s (faster, more frequent, smaller). Best score is stored on the phone.
* **Hands.** MediaPipe Pose (lite) runs on its own thread every 2nd frame (every 3rd when the phone is very hot); the pose thread is never waited for.
</details>

<details>
<summary><b>🔬 ML workflow (Colab, never on the phone)</b></summary>

```mermaid
flowchart LR
    A["Public datasets<br/>(Roboflow Universe)"] --> M["01_dataset<br/>merge + class mapping"]
    O["Own court frames<br/>(clean JPEGs from the app)"] --> M
    M --> T["02_train<br/>YOLO26n, T4 GPU"]
    T --> E["03_export<br/>LiteRT INT8, calibrated"]
    E --> B["Phone benchmark<br/>ms / FPS / thermal"]
    B --> S["assets/*.tflite"]
```

Notebooks in [`ml/notebooks/`](ml/notebooks) are generated by scripts in [`ml/scripts/nbgen/`](ml/scripts/nbgen), mount Drive, are re-runnable and checkpoint. Large files (datasets, weights, recordings) are **not** committed.
</details>

---

## 🧰 Tech stack

| Layer | Choice |
|---|---|
| App | Java (no Kotlin in `src/`), Android minSdk 26, CameraX 1.6, ConstraintLayout, Material components |
| Inference | LiteRT `CompiledModel` (GPU → GPU+CPU → CPU fallback), MediaPipe Tasks Vision (Pose Landmarker lite) |
| Detector | Ultralytics YOLO26n, 320 px, INT8; ball / rim (shots), dribble-tuned ball, person (256 px) |
| Make/miss | 60-tree gradient-boosted ensemble, trained with scikit-learn, weights compiled into a Java class |
| Tracking | Constant-acceleration Kalman filters, One-Euro landmark filter |
| Tooling | JUnit 4 (282 tests), Python 3 (analysis, labelling, training), Google Colab (T4) |

---

## 🚀 Getting started

**Requirements:** Android Studio (its bundled JDK), an Android phone (8.0+) with USB debugging, optional Python 3 for the tooling.

```bash
git clone https://github.com/Akio168/BenchWarmer.git
cd BenchWarmer/android
# Windows: set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr
./gradlew assembleDebug testDebugUnitTest      # build + unit tests
./gradlew installDebug                          # install on the connected phone
```

**Models.** Model weights are not in the repository. Train them in Colab (`ml/notebooks/01_dataset` → `02_train` → `03_export`) and copy the `.tflite` files into `android/app/src/main/assets/`:

| File (name decides how the app uses it) | Used for |
|---|---|
| `yolo26n_320_ballrim_v1_int8.tflite` | shot tracker (ball + rim) |
| `yolo26n_320_ballrim_dribble_v1_int8.tflite` | dribble screen only (optional, much better on a blurred ball) |
| `yolo26n_256_ballrimperson_v2_int8.tflite` | person detector for the shot map (optional) |
| `pose_landmarker_lite.task` | pose / dribble game (already committed) |

<details>
<summary><b>Using the app</b></summary>

* **Start screen:** pick *Shot tracker* or *Dribble trainer*. **☰ → Switch mode** (shot tracker) or **Home** (dribble) comes back.
* **Shot tracker:** phone on a tripod, landscape, rim and shooter in view. Set the camera position in **Settings** (sideline / behind / centre). **Fix last** flips the last verdict (hold = "not a shot"); **☰ → Calibrate court** then **Shot map** for positions; **Block note** tags a recording.
* **Dribble trainer:** lean the phone about 3 m in front of you, screen towards you; choose **Timed / Free / Game** and press the start button.
* **Recordings** go to `/sdcard/Android/data/com.benchwarmer/files/sessions/` (`adb pull`).
</details>

---

## 🧪 How it is evaluated

Every labelled court session is registered once and **every change is scored against all of them**:

```text
phone ──adb pull──▶ session CSV + clean frames
        make_review_sheet.py ──▶ label the shots (MAKE / MISS / NOT_A_SHOT)
        ingest_labels.py ──▶ docs/labels + docs/sessions_registry.csv
        gradlew testDebugUnitTest --tests "*ScoreboardReportTest"
              └─▶ per session & per camera: rules vs shipped app vs models,
                  non-shots counted, fake makes / misses, attempts found
```

Models are judged on **whole held-out sessions**, never random shots (shots of one session leak into each other). Step-by-step: [`docs/session_workflow.md`](docs/session_workflow.md). A 3D shot simulator (physics, virtual cameras, detector noise) backs the unit tests ([`docs/simulator.md`](docs/simulator.md)).

<details>
<summary><b>Engineering notes and negative results</b></summary>

* [`docs/makemiss_model.md`](docs/makemiss_model.md): the make/miss model, hold-out tables, why a model trained on real shots alone was not adopted.
* [`docs/depth_hint.md`](docs/depth_hint.md): ball size as a depth cue does **not** separate bounce-outs (rejected).
* [`docs/roi_test_2026-12-06.md`](docs/roi_test_2026-12-06.md): the centre-camera crop pass.
* [`docs/dribble_detector_v1.md`](docs/dribble_detector_v1.md): the blurred-ball problem and the tuned detector.
* [`docs/benchmarks.md`](docs/benchmarks.md): ms/frame, FPS and thermal numbers per model on the phone.
</details>

---

## 📁 Repository layout

| Path | Contents |
|---|---|
| `android/app/src/main/java/com/benchwarmer/camera/` | CameraX, frame conversion, FPS, gyroscope monitor, clean-picture saver |
| `.../ml/` | YOLO detector (LiteRT), pose estimators, `VisionPipeline`, `DribblePipeline` |
| `.../tracking/` | Kalman ball tracker, rim tracker, shake detector, shooter tracker, landmark smoother |
| `.../shots/` | shot rules, session, recorder, make/miss model, court model, calibration, homography |
| `.../dribble/` | dribble counter, rounds, colour finder, hand tracker, star game |
| `.../ui/`, `.../data/` | overlays, shot map and calibration views, best-score store |
| `android/app/src/test/` | unit tests, simulator (`sim/`), scoreboard and replay reports |
| `ml/` | Colab notebooks, notebook generators, training and labelling scripts |
| `docs/` | design specs, plans, measured results, benchmarks, session registry and labels |

---

## 🗺️ Roadmap

- [x] Phase 0-1: CameraX preview, YOLO + MediaPipe on the phone, benchmarks
- [x] Phase 2: custom ball / rim detector (+ person, + dribble-tuned)
- [x] Phase 3: shot tracker with make/miss logic, motion compensation, session recorder
- [x] Phase 4: shot map: calibration, homography, zones (accuracy on a real court still to measure)
- [x] Phase 5: dribble counter (live test passed) · Free mode and Star game built
- [ ] Verify the Star game on the phone: layout, hand tracking share, FPS, heat
- [ ] More labelled sessions per camera (the make/miss model is data-limited)
- [ ] Lazy low-power shot mode to reduce heat
- [ ] Phase 6: history screen (Room), settings polish, thermal / battery test, release build

---

## 🤝 Contributing

Issues and pull requests are welcome. Please keep core logic in plain Java with unit tests, report accuracy per camera and on whole held-out sessions, and never commit datasets, weights or personal footage. Start with [`docs/session_workflow.md`](docs/session_workflow.md) and the scoreboard test.

---

## Optional: back up your history

The app works fully offline. To back up sessions, dribble rounds and the player card:

1. Create a free [Supabase](https://supabase.com) project and run `backend/supabase/schema.sql` in its SQL editor.
2. Add `supabase.url=...` and `supabase.key=...` (the **publishable** key, never the secret one) to `android/local.properties`.
3. Build and install, then open Settings > Back up.

Videos, pictures and recordings are never uploaded. Supabase's built-in email only reaches members of your own Supabase team.

## 📜 License and third-party notices

The **source code of this repository is released under the [MIT License](LICENSE)** © 2026 Sakamoto Akio.

MIT covers *this repository's code*. Some things you may build or add with it carry their own terms (this is a summary, not legal advice):

| Component | Licence | Note |
|---|---|---|
| Ultralytics YOLO (training / export in the notebooks) | **AGPL-3.0** | not part of the repo's source. Weights **trained or exported with Ultralytics** are derivative works under AGPL-3.0 and are therefore **not** in this repository; if you distribute an app that bundles such weights, AGPL-3.0 obligations apply to that distribution. For a commercial product use a different detector or an Ultralytics enterprise licence. |
| MediaPipe Tasks, `pose_landmarker_lite.task` (committed) | Apache-2.0 | Google |
| LiteRT, CameraX, AndroidX, Material components | Apache-2.0 | |
| Barlow and Barlow Condensed fonts (`res/font`) | SIL Open Font License 1.1 | © The Barlow Project Authors; licence text in `assets/licenses/Barlow-OFL.txt` |
| Training datasets (Roboflow Universe sources) | per dataset | listed with links in [`docs/datasets.md`](docs/datasets.md); some licences are still marked "to confirm". Images are not redistributed here. |
| Test videos used during development | third-party, no licence | private use only, **not** in the repository |

---

## 🙏 Acknowledgements

Public basketball datasets on Roboflow Universe ([credits](docs/datasets.md)), the Ultralytics, MediaPipe, LiteRT and CameraX teams, and the open-source basketball-analytics projects that served as references ([`docs/park_vision_demos.md`](docs/park_vision_demos.md)).

<div align="center">

*BenchWarmer is a learning project: built in the open, measured honestly.*

</div>
