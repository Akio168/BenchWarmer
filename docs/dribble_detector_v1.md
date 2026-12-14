# Dribble ball: colour finder (done) + detector retraining data (prepared)

Status 2026-12-15. Background: in the 2026-12-14 rounds (phone ~3 m away, whole ball path in view) the YOLO ball detector found the
motion-blurred ball in only 23-36 % of frames; the counter saw 9 of the developer's real ~95 dribbles in the 60 s round
(`dribble_20261214_185058`, 12 FPS). The ball is clearly visible in almost every picture, as an orange smear.

## 1. Colour finder (shipped in the dribble screen)
`dribble/ColorBallFinder` (plain Java) + `ml/FrameSampler` (Android: small 160 px upright copy of the frame). Per frame: HSV threshold
(hue 3..18 on the 0..179 scale, saturation >= 100, value >= 100), open 3x3, close 5x5, connected blobs filtered by size (area >= 40 px, sides 6..60
on the 160 px picture), compactness (aspect >= 0.45, fill >= 0.40); the best blob is the ball (class `ballcolor`, id 3 in the CSV).
Colour numbers come from the sharp YOLO detections of the same pictures (ball hue 5 %..95 % = 4..15, median 6; the dark red court and the
jersey fall outside at saturation >= 100). **Adaptive:** every confident YOLO ball (score >= 0.60) teaches the finder the ball colour
(hue histogram of the middle of the box, range = 5th percentile - 1 .. 95th + 2, after >= 600 samples), so a different ball or light is followed.
Use in the app: the finder runs every frame and is RECORDED every frame (class 3); the counter gets it only when YOLO has no confident ball
in that frame. `DribblePipeline.USE_COLOUR_FINDER` switches it off (old behaviour). `DribbleCounter` is unchanged.

### Measurements (597 saved pictures of the 5 rounds, 3 per second, python prototype and the Java port on the same pictures)
| | pictures with a ball found |
|---|---|
| YOLO, score >= 0.30 (what the counter got) | 175 (29 %) |
| colour blob, Python prototype | 559 (94 %) |
| colour blob, Java port | 554 (93 %) |
| either | 556 (93 %) |
Where both found something, the boxes overlap (IoU > 0.3) in 155 of 173 pictures (90 %).
**By eye, on a random sample of 48 pictures** (blob boxes drawn; `docs` does not keep the images): about 36 pictures had the blob on the ball
(sharp, blurred, and cut by the bottom edge), about 4 had a false blob (small boxes on the chin/neck, one on a bare leg; ~8 %), about 2 had a
visible ball with no blob (~4 %), the rest had no ball in view (person leaning in, close-ups when the phone moved). Counts are by eye, not exact.

### NOT verified
* The counter has not been run with colour input: the saved pictures are only ~3 per second (the old screen videos were deleted), so there is no
  continuous recording to replay. `DribbleReplayReportTest` now reads class 3 and prints "YOLO only" next to the replay, so every NEW round
  (recorded with the finder) can be replayed offline: compare "replay" with "YOLO only" and with the developer's own count.
* FPS cost on the phone (the phone was locked when I tried to start the screen). Expected a few ms (160x120 pixels), the HUD now shows
  `colour x.x ms` next to the ball model time.
* Other balls / courts / light (only one ball, one shirt, one court were seen). False blobs can come from skin or orange clothes; the counter's
  own rules (follow gate, same-spot skip) handle static ones, but this is untested.

## 2. Detector retraining data (prepared, nothing trained)
`python -I ml/scripts/prep_dribble_review.py` -> `ml/data/bw_dribble_v1_review.zip` (46 MB, git-ignored): 370 pictures
(train 270 from rounds 184736 / 184902 / 184929 / 185008, validation 100 = the whole 60 s round 185058; file names start with `train_` / `val_`).
76 % of them are pictures where YOLO found nothing (the blurred ones). Pre-labels (YOLO txt, class 0 `ball`): the colour blob box (covers the whole
smear), or the YOLO box when it agrees; 28 pictures have no pre-label. `review/manifest.csv` says where each label came from.
**The pre-labels are only a start**: false ones (leg, chin) must be deleted, missed balls added, smear boxes made sensible.

## 3. Training notebook and app side (prepared 2026-12-15, NOT run)
* `ml/notebooks/11_train_dribble_v1.ipynb` (generator `ml/scripts/nbgen/make_11.py`, syntax-checked only): fine-tunes `yolo26n_320_ballrim_v1/weights/best.pt`
  (imgsz 320, SGD lr0 0.002, <= 50 epochs, patience 15) on your REVIEWED dribble pictures (train_* repeated x4) + a small public slice (1,500 train / 300 val
  pictures of `bw_ballrim_v1.zip`, so sharp and small balls are not forgotten), validates on the held-out round (val_* = the whole 60 s round 185058).
  Saves to `MyDrive/BenchWarmer/runs/yolo26n_320_ballrim_dribble_v1/`, INT8 export to `MyDrive/BenchWarmer/models/ballrim_dribble_v1/yolo26n_320_ballrim_dribble_v1_int8.tflite`.
  Without the reviewed zip it falls back to the pre-label zip in a printed **SAFE MODE** (only pictures with a ball box, validation numbers NOT meaningful: with
  the current pre-labels 245 of 270 train pictures and 97 of 100 val pictures have a ball box).
* App: the DRIBBLE screen picks the best model in `assets/` with `ModelInfo.dribbleModelRank`: a file with `_dribble_` and `ballrim` and `_320_` (rank 4) > v1 ball/rim 320 (3)
  > v2 ball/rim/person 320 (2) > stock COCO 320 (1). The SHOT tracker never lists or picks `_dribble_` files (`ModelInfo.isShotDetectorCandidate`, like `_pose_` files).
  The file name keeps `ballrim`, so the labels are read as ball/rim. The colour finder stays as it is (second source when YOLO has no confident ball). Tests: `ModelInfoTest`.

### Steps for the developer
1. Upload `ml/data/bw_dribble_v1_review.zip` (46 MB) to Drive `MyDrive/BenchWarmer/datasets/`; also import its `review/` folder (images + YOLO txt) into Roboflow or CVAT
   (object detection, one class `ball`).
2. Review the 100 `val_` pictures first (they decide the honest number), then the 270 `train_` ones. Delete false boxes (chin, leg), ADD missed balls - the blurred ones
   above all - and label only the ball. A ball cut by the bottom edge gets a box up to the edge; no box when the ball is not in the picture. Keep the file names.
3. Export in YOLO format and save it on Drive as `datasets/bw_dribble_v1_reviewed.zip` (flat or Roboflow folders both work; the notebook splits by the `train_` / `val_` file-name prefix).
4. Colab: upload `ml/notebooks/11_train_dribble_v1.ipynb`, Runtime -> **T4 GPU**, Run all (15-30 min). Paste to Claude: the table of step 5, the two lines of step 6 and the table of step 8.
5. If it passes: Claude (or you) copies `yolo26n_320_ballrim_dribble_v1_int8.tflite` into `android/app/src/main/assets/` (git-ignored) and installs; benchmark note in `docs/benchmarks.md` (ms per frame, FPS).
6. Live test: a 60 s round with the phone ~3 m away, count your own dribbles, send me the app's count and pull `dribble_*.csv`; replay report compares replay / YOLO only / your count.

### Pass criterion
* Held-out round (reviewed labels): ball recall at the app's threshold (score >= 0.30, step 6) **clearly above v1's** (v1 sees the ball in ~29 % of the pictures), INT8 file not much worse than the FP32 model.
* Live: the 60 s round count **within ~10 % of your own count**.
* The public-test numbers (ball mAP50 >= 0.80) only matter if this model were ever used for shots: it is not.

### What to expect (honest)
* Blurred-ball recall should rise a lot (that is what the labels teach); the colour finder keeps helping where YOLO still misses.
* The model is scene-specific: one player, one ball, one court, one shirt. A different ball or light may fall back to v1 behaviour: record rounds in another place before trusting it.
* Same network size as v1: FPS should not change (check anyway), the colour finder adds a few ms.
* If the reviewed labels are few or noisy the gain shrinks; the validation round is a single 60 s round (100 neighbouring pictures), so the numbers are coarse.
