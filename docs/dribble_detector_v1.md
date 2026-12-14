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

### Steps for the developer
1. Upload `ml/data/bw_dribble_v1_review.zip` to Drive `MyDrive/BenchWarmer/datasets/` (and to Roboflow/CVAT: new project "object detection", class `ball`, import
   the `review/` folder: images + YOLO txt).
2. Review the 100 `val_` pictures first (they give the honest number), then the 270 `train_` ones. Rules: label ONLY the ball; label it when it is
   blurred (box around the whole smear); a ball cut by the bottom edge gets a box up to the edge; no label if the ball is not in the picture.
3. Export in YOLO format, put the result on Drive as `datasets/bw_dribble_v1_reviewed.zip`.
4. Later (not built yet): a Colab notebook `11_train_dribble_v1` fine-tunes the v1 ball/rim detector (`runs/yolo26n_320_ballrim_v1/weights/best.pt`)
   on public data + these pictures (own pictures repeated), pass criteria: public-test ball mAP50 >= 0.80, recall on the reviewed `val_` round clearly
   above v1's, then INT8 export and a phone benchmark.
