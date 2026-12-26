# On-device benchmarks (Redmi Note 13 4G)

Add a row after every model or pipeline change.

| Date | Model | Input size | Quantization | Delegate | ms/frame | End-to-end FPS | Notes |
|---|---|---|---|---|---|---|---|
| 2026-11-10 | none (camera only, Phase 0) | 640×480 analysis | – | – | – | 30.5 | Baseline: CameraX preview + analysis, no models. |
| 2026-11-10 | MediaPipe pose_landmarker_lite (float16 .task) | 480×640 upright | FP16 | GPU / CPU | 80–180 | 5–17 | **INVALID – phone thermal status SEVERE (3), skin 46 °C, charging.** Re-run cool. Bitmap convert+rotate also 12–50 ms while throttled. |
| 2026-11-10 | yolo11n stock COCO | 320 | FP32 | GPU+CPU (GPU-only failed) | 90.5 | 8.9 | YOLO only. Thermal OK (0). Fast-charging over USB. |
| 2026-11-10 | yolo11n stock COCO | 320 | INT8 | GPU+CPU (GPU-only failed) | 53.7 | 13.0 | YOLO only. Thermal OK (0). |
| 2026-11-10 | yolo26n stock COCO | 320 | FP32 | GPU+CPU (GPU-only failed) | 89.6 | 9.4 | YOLO only. Thermal OK (0). |
| 2026-11-10 | yolo26n stock COCO | 320 | INT8 | GPU+CPU | 89.1 | 9.1 | YOLO only. Thermal SEVERE (3) – throttled. |
| 2026-11-10 | yolo11n stock COCO | 320 | FP32 | CPU (XNNPACK, 4 thr) | 100.2 | 8.1 | YOLO only. Thermal SEVERE (3). |
| 2026-11-10 | yolo11n stock COCO | 320 | INT8 | CPU (XNNPACK, 4 thr) | 60.8 | 12.2 | YOLO only. Thermal SEVERE (3). |
| 2026-11-10 | yolo26n stock COCO | 320 | FP32 | CPU (XNNPACK, 4 thr) | 105.8 | 7.7 | YOLO only. Thermal SEVERE (3). |
| 2026-11-10 | yolo26n stock COCO | 320 | INT8 | CPU (XNNPACK, 4 thr) | 53.8 | 13.4 | YOLO only. Thermal SEVERE (3) – best result despite throttling. |
| 2026-11-10 | MediaPipe pose lite | full frame | FP16 | GPU, every frame | 86.6 | 9.0 | Pose only. Thermal SEVERE (3). |
| 2026-11-10 | MediaPipe pose lite | full frame | FP16 | CPU, every frame | 80.2 | 10.5 | Pose only. Thermal SEVERE (3). |
| 2026-11-10 | MediaPipe pose lite | full frame | FP16 | GPU, every 2nd frame | 66.8 | 18.7 | Pose only. Thermal SEVERE (3). |
| 2026-11-10 | MediaPipe pose lite | full frame | FP16 | CPU, every 2nd frame | 81.4 | 16.5 | Pose only. Thermal SEVERE (3). |

### 2026-11-10 findings (Phase 1, first real run)
- Phone was **fast-charging over USB**; thermal went OK → SEVERE in < 1 min of inference. Re-test unplugged (Wi-Fi adb) before drawing thermal conclusions.
- **GPU-only never works** for the YOLO exports on the Adreno 610: LiteRT falls back to GPU+CPU (some layers unsupported), which is no faster than CPU.
- **INT8 is ~40% faster than FP32** (54–61 ms vs 90–106 ms). FP32 is out.
- yolo11n vs yolo26n INT8: same speed (~54 ms). Choose between them on Phase 2 accuracy (mAP for `ball`).
- Pose lite: ~80 ms per run on this chip when throttled. Every-2nd-frame helps.
- Bitmap convert + rotate costs ~12 ms every frame – pure overhead, to be removed.
- Sequential YOLO INT8 (54) + pose every 2nd (~40 avg) + convert (12) ≈ 110 ms ≈ 9 FPS → **below the 15 FPS target**. Needs: run pose (GPU) in parallel with YOLO (CPU), drop the bitmap copy, possibly pose every 3rd frame.
- 416 input is not affordable; **stay at 320**.

### 2026-11-10 — after speed fixes (reused bitmaps, pose on its own thread in parallel with YOLO)
Person in view (developer, close-up). Thermal OK (0) for the whole run. Phone charging over USB.

| Date | Model | Input size | Quantization | Delegate | ms/frame | End-to-end FPS | Notes |
|---|---|---|---|---|---|---|---|
| 2026-11-10 | MediaPipe pose lite | full frame | FP16 | GPU, every frame | 62.9 | 13.1 | Pose only, person tracked. |
| 2026-11-10 | MediaPipe pose lite | full frame | FP16 | CPU, every frame | 72.7 | 11.3 | Pose only, person tracked. |
| 2026-11-10 | yolo26n INT8 + pose | 320 / full | INT8 / FP16 | YOLO CPU ∥ pose GPU every frame | 81.5 total (YOLO 59, pose 71) | 11.8 | Parallel. |
| 2026-11-10 | yolo26n INT8 + pose | 320 / full | INT8 / FP16 | YOLO CPU ∥ pose CPU every frame | 99.2 total (YOLO 61, pose 89) | 9.7 | Both on CPU compete. |
| 2026-11-10 | yolo26n INT8 + pose | 320 / full | INT8 / FP16 | YOLO CPU ∥ pose GPU every 2nd | 83.4 total (YOLO 60, pose 82) | **12.5** | **Best so far.** |
| 2026-11-10 | yolo26n INT8 + pose | 320 / full | INT8 / FP16 | YOLO CPU ∥ pose CPU every 2nd | 83.3 total | 11.5 | |
| 2026-11-10 | yolo26n INT8 + pose | 320 / full | INT8 / FP16 | YOLO CPU ∥ pose GPU every 3rd | 74.7 total | 12.4 | No gain over every 2nd: YOLO is now the limit. |
| 2026-11-10 | yolo26n INT8 + pose | 320 / full | INT8 / FP16 | YOLO CPU ∥ pose CPU every 3rd | 80.6 total | 11.7 | |

Findings:
- Pose with a person in view: 63 ms GPU / 73 ms CPU (no person = 100–120 ms: detector re-runs every frame).
- Pose on GPU + YOLO on CPU in parallel is the right split (both on CPU fight for cores).
- Bitmap convert is now 9 ms (fast-copy path confirmed, rowStride 2560); rotation draw is most of it.
- Ceiling now ≈ YOLO (~58) + convert (~9) + overhead ≈ 75 ms ≈ 13 FPS. **15 FPS needs a cheaper YOLO** (skip rotation, smaller input e.g. 256, or get YOLO fully onto the GPU).

### 2026-11-10 — rotation folded into YOLO's letterbox draw; pose rotates its own copy on the pose thread
Person in view. Thermal OK (0) throughout. Phone charging over USB. Single ~14 s samples (±~5 ms noise).

| Date | Model | Input size | Quantization | Delegate | ms/frame | End-to-end FPS | Notes |
|---|---|---|---|---|---|---|---|
| 2026-11-10 | yolo26n stock | 320 | INT8 | CPU | 65.6 total (infer 58) | 14.8 | YOLO only. Bitmap convert 9 → 0.5 ms. |
| 2026-11-10 | yolo26n stock | 320 | INT8 | GPU+CPU | 59.5 total (infer 53) | 15.9 | YOLO only. Fastest YOLO when cool (earlier 89 ms was throttled). |
| 2026-11-10 | yolo26n + pose | 320 / full | INT8 / FP16 | YOLO GPU+CPU ∥ pose GPU every 2nd | 82.0 total | 10.6 | |
| 2026-11-10 | yolo26n + pose | 320 / full | INT8 / FP16 | YOLO GPU+CPU ∥ pose GPU every 3rd | 66.1 total (YOLO 55, pose 74) | **15.1** | **Best – meets 15 FPS target. New app default.** |
| 2026-11-10 | yolo26n + pose | 320 / full | INT8 / FP16 | YOLO CPU ∥ pose GPU every 3rd | 84.9 total | 11.1 | |
| 2026-11-10 | yolo26n + pose | 320 / full | INT8 / FP16 | YOLO GPU+CPU ∥ pose CPU every 3rd | 74.4 total | 12.4 | |
| 2026-11-10 | yolo26n + pose | 320 / full | INT8 / FP16 | YOLO CPU ∥ pose CPU every 3rd | 76.0 total | 13.7 | |
| 2026-11-10 | yolo26n + pose | 320 / full | INT8 / FP16 | YOLO GPU+CPU ∥ pose GPU every frame | 88.2 total | 11.3 | |

Findings:
- Skipping the separate rotation step removed ~9 ms/frame.
- GPU-only YOLO still fails ("Failed to compile model" from LiteRT – an op the Adreno 610 GPU delegate can't run); GPU+CPU partitioning works and is the fastest for INT8 when the phone is cool.
- Pose is the remaining bottleneck (~75–90 ms per run, and it slows YOLO a bit while running).
- **Phase 1 decision: yolo26n (or yolo11n) nano, 320, INT8, LiteRT GPU+CPU; pose lite on GPU every 3rd frame → ~15 FPS.** Still to confirm with a longer run and a 20-min thermal test (unplugged). 256 input pending export.

### 2026-11-10 — 20-minute heat test (unplugged, Wi-Fi adb)
App default: yolo26n 320 INT8 (LiteRT GPU+CPU) ∥ pose lite GPU every 3rd frame. Phone unplugged the whole time,
app on screen the whole time, mostly no person in view (pose ≈ 94 ms = detector re-running → slightly pessimistic).
Raw log (every 30 s): `docs/data/2026-11-10_heat_test_20min.csv`.

| Phase | Samples | Avg FPS | YOLO ms | Pose ms | Total ms |
|---|---|---|---|---|---|
| Thermal OK (0–4.5 min) | 8 | 13.1 | 56.1 | 94.9 | 73.7 |
| Thermal SEVERE (4.8–20 min) | 30 | 12.1 | 62.9 | 93.4 | 80.7 |
| Whole run | 38 | 12.3 | 61.5 | 93.7 | 79.2 |

Findings:
- **Thermal status went OK → SEVERE (3) after ~4.8 min even unplugged**, and stayed there; skin sensor ≈ 46.6 °C. Charging was not the whole cause. Never reached CRITICAL; no crash, no shutdown.
- FPS stayed 11–14 while throttled (one dip to 5). **Fails the CLAUDE.md budget** (≥15 FPS sustained, no overheating in 20 min).
- Temperature columns other than skin look frozen in this log: the script read Android's *cached* temperature list. Fix the parsing before the next thermal test; thermal *status* is reliable.
- Implication for design: don't run both models flat-out. Mode-specific pipelines (shot mode = YOLO, pose only around a shot; dribble mode = pose + light ball check), idle/low-rate when no ball, try 256 input, lower brightness.

### 2026-11-12 — custom ball/rim detector (Phase 2, `ballrim_v1`)
Trained on 8.8k public images (see `docs/datasets.md`). Accuracy on the 637-image test set after INT8:
320 → ball mAP50 0.821 (P 0.913, R 0.762), rim 0.994; 256 → ball 0.746 (R 0.673), rim 0.993.
Phone cool (thermal 0), charging over USB, single ~14 s samples.

| Date | Model | Input size | Quantization | Delegate | ms/frame | End-to-end FPS | Notes |
|---|---|---|---|---|---|---|---|
| 2026-11-12 | yolo26n ballrim_v1 | 320 | INT8 | GPU+CPU | 58.1 infer / 63.5 total | 14.5 | YOLO only. |
| 2026-11-12 | yolo26n ballrim_v1 | 320 | INT8 | CPU | 50.6 infer / 55.2 total | 16.9 | YOLO only. |
| 2026-11-12 | yolo26n ballrim_v1 | 256 | INT8 | GPU+CPU | 34.8 infer / 37.7 total | 22.8 | YOLO only. ~40% faster but ball recall 0.67 vs 0.76. |
| 2026-11-12 | yolo26n ballrim_v1 + pose | 320 / full | INT8 / FP16 | GPU+CPU ∥ pose GPU every 3rd | 55.7 infer / 68.4 total | 14.2 | App default. |

Live check (phone filming a basketball video on a monitor): ball 86%, rim 90% boxed correctly;
ball inside the net was not detected (occluded) – relevant for Phase 3 make logic.

## 2026-12-05 — v2 detector (ball, rim, person) and the two-detector set-up

**v2 accuracy (test set, 637 images, same ball/rim labels as v1)** – PyTorch / INT8 .tflite from `03_export`:

| model | ball mAP50 / recall | rim mAP50 | person mAP50 / recall |
|---|---|---|---|
| v1 320 (PyTorch) | 0.832 / 0.760 | 0.994 | – |
| v1 320 INT8 | 0.821 / 0.762 | 0.994 | – |
| v2 320 (PyTorch) | 0.679 / 0.650 | 0.989 | 0.965 / 0.933 |
| v2 320 INT8 | 0.677 / 0.654 | 0.988 | 0.962 / 0.934 |
| v2 256 INT8 | 0.621 / 0.598 | 0.978 | 0.956 / 0.919 |

v2 loses 15 points of ball mAP50 against v1 → **not used as the main detector**. Plan: v1 (ball, rim) every frame; v2 only for
PEOPLE about 3 times a second, and only when needed (a court calibration exists, pose is on, or the "persons" benchmark extra).

**Cost of the second detector** (Redmi Note 13, phone at thermal SEVERE during both runs, so throttled; 640x480, pose off):

| set-up | FPS | total per frame |
|---|---|---|
| v1 320 INT8 GPU+CPU only (default) | 16.3 | 57 ms |
| + stock COCO 320 INT8 on CPU as person detector, every 4th frame | 12.4 | 75 ms (the person model needs ~70 ms per run) |

The 256-px v2 file should be about half the time per run (CPU, 17.7 vs 21.7 ms on a Colab CPU in the export run) – **to be measured
on the phone** once `yolo26n_256_ballrimperson_v2_int8.tflite` is copied into `assets/`. Re-measure when the phone is cool.

**Measured 2026-12-05 with the v2 256 file as person detector** (phone cool, thermal OK, picture 1280x960, pose off, 40 s each):

| set-up | FPS (readings) | total per frame |
|---|---|---|
| v1 320 INT8 GPU+CPU only | 12.8 / 14.8 | 65-80 ms |
| + v2 256 INT8 on CPU every 5th frame (loaded: `Person detector: yolo26n_256_ballrimperson_v2_int8.tflite -> CPU`) | 12.4-14.3 | 61-73 ms |

The person detector costs roughly 1 FPS on average, far less than the stock COCO model (16.3 -> 12.4 FPS). Heat over 20 minutes not measured yet.

## 2026-12-05 — 17-point YOLO pose (yolo26n-pose INT8 256) on a crop, first phone numbers
Phone in thermal SEVERE (throttled; the ball/rim detector itself needed 70 ms instead of 50 ms), 1280x960, recording + picture saving on,
nobody in front of the camera (so the crop was the whole picture), pose and detector in parallel threads:

| pose option | pose ms per run | pipeline FPS |
|---|---|---|
| 17-point, CPU, every frame | 67 | 10.6 |
| 17-point, GPU+CPU, every frame | 65-66 | 10.9-11.3 |
| MediaPipe lite (earlier, cool phone) | 75-90 | ~14 with pose every 3rd frame |

So the 17-point model is NOT dramatically faster than MediaPipe lite on this phone (guess ~45-50 ms when cool; not measured cool). GPU adds nothing
(it probably runs on the CPU). Not yet measured: cool phone, 640 width, a person in view (crop + skeleton coverage), the 192-px file.

## 2026-12-06 — rim crop pass for the centre camera (`VisionPipeline.addRoiBalls`)
Second run of the SAME ball detector (v1 INT8 320, GPU+CPU) on a native-resolution crop around the rim, only with camera `center`: every frame while a shot is in
progress, every 3rd frame otherwise. Phone cool (thermal OK), 1280x960, pose off, nothing in view (crop at the picture centre, forced on every frame = WORST case):

| set-up | FPS | total per frame |
|---|---|---|
| main detector only | 12.8-14.4 | 61-64 ms |
| + crop pass on EVERY frame (`--ez roi true`) | 8.1-8.8 | 112-117 ms |

The crop run costs ~50 ms (the same as the main pass). In real use it runs on about a third of the frames between shots and on every frame during a shot, so the
average should land around 11 FPS with dips to ~8-9 FPS while a shot is in flight (estimate, not measured on court). Heat over 20 minutes not measured.
Benefit (offline, docs/roi_test_2026-12-06.md): ball found in 56 % instead of 34 % of the flight frames.

## 2026-12-15 — dribble detector v1 (`yolo26n_320_ballrim_dribble_v1_int8`) + colour finder, live on the phone
- Model: yolo26n, input 320x320, INT8, LiteRT (same network as the shot detector, fine-tuned on blurred dribble frames); front camera 640x480, dribble screen only; colour finder (`dribble/ColorBallFinder`) every frame on a 160 px copy.
- Phone (Redmi Note 13 4G), live HUD during two 60 s rounds (`dribble_20261215_211811`, `..._211935`): ball model **52-59 ms/frame**, colour finder **4.7-5.0 ms**, **13-16 FPS** (replay of the recordings: 15.4 / 15.0 FPS over the whole recording). Pass bar >= 12 FPS: met.
- Ball found by the new model at score >= 0.30: 77 % / 83 % of frames (old v1 detector on the 12-14 rounds: 23-36 %); colour blob present in 53 % of frames; either 88 % / 87 %.
- Counts (developer's own count 112 for the 211935 round): app 106 (-5.4 %); replay with the YOLO detections only 104, with the colour finder 106; second round 211811: 129 live, 123 YOLO only (own count not given). Old detector on a comparable round (12-14 185058): 9 of the real 95.
- Heat/thermal not measured for this model.

## 2026-12-16 - dribble game (Game mode): NOT MEASURED YET
Built and installed; no numbers yet. Nothing in this section is measured. To measure on the Redmi Note 13 4G (phone unlocked, cool at start, 60 s rounds about 3 m from the phone, both hands free):
- FPS in Game mode (top line of the screen). Pass bar: >= 10 FPS, as relaxed for shot mode (the Timed dribble bar was 12).
- Pose ms per run ("pose ... ms" on the top line) and the effective every-N frame rate (2nd frame; 3rd when thermal severe).
- Thermal state after 60 s of Game mode.
- Wrist-tracked share of frames while dribbling (frames with both hand circles from pose). Pass bar: >= 80 %.
- Catch latency feel: a star put on the hand is caught within about 0.3 s in 9 of 10 tries, with either hand.
- Dribble count in Game mode vs a Timed round of the same length (from `dribble_*.csv`).

## 2026-12-26 – court detector v4 installed

`yolo26n_320_ballrim_court_v4_int8.tflite`, 320, INT8, LiteRT GPU+CPU; pose off, person detector (v2 256, CPU) every 5th frame, 640x480. Idle run of about 10 s indoors right after install: 11.4 / 13.0 / 15.1 FPS, inference 51-60 ms. Same speed range as v1; heat and a long session not measured.
