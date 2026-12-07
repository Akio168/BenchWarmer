# Shot detector v3 (ball + rim), trained on our own court frames

Status 2026-12-08: data and notebooks prepared, **nothing trained yet**. The notebooks were not run (no Colab access from here).

## Why
v1 (public data only) misses balls in our own conditions: blurred, tiny at the centre camera (about 10 px at 1280x960, about 3 px after the 320 letterbox),
hidden by the shooter or the net. The shot rules depend on seeing the ball, and the real-court tests (docs/real_sessions_2026-12-05.md,
docs/roi_test_2026-12-06.md) showed the ball detector is the limit at the centre view. v3 = v1 fine-tuned on our own frames.

## Defaults chosen (easy to change)
* Classes: **ball, rim** only. People stay with the v2 person detector; `ball_in_net` is a later idea (needs `ModelInfo`, `DetectionLog` and `ShotDetector` changes).
* Fine-tune from the v1 weights (`MyDrive/BenchWarmer/runs/yolo26n_320_ballrim_v1/weights/best.pt`), 320 px, SGD lr0 0.002, up to 50 epochs (patience 15),
  on public data (`bw_ballrim_v1.zip`) + own frames repeated x3, so what v1 learned is not forgotten.
* Validation = whole sessions: **2026-12-07** (side `session_20261207_185721`, centre `session_20261207_204537`) is validation, earlier days
  (`session_20261205_174623`, `_173640`, `_174215` centre; `_180751` side) are training. Neighbouring frames never leak across the split.
* Centre view: besides the full 1280x960 frames, the **same native-resolution rim crop the app feeds the model** (`VisionPipeline.addRoiBalls`: width
  max(320, 8 x rim width), height 0.75 x width, centred 0.35 height below the rim) is saved as a second image set, so the model trains on what it sees.

## What was built (2026-12-08)
`ml/scripts/prep_v3_dataset.py` (PC, phone connected; `--no-pull` reuses pulled frames): selects up to 500 frames per session (70 % `clip` frames between
attempt start and the end of a shot / just before release, 30 % `bg`, at least 0.3 s apart), pulls them with adb to `ml/data/v3_frames/<session>/`,
writes pre-labels from the recording CSV (rim = median of rim detections with score >= 0.5 within +-2 s, ball = detections with score >= 0.5 in that exact frame),
makes the centre crops, and writes two zips (git-ignored, `ml/data/`):

| file | size | content |
|---|---|---|
| `bw_own_v3.zip` | 426 MB | YOLO layout images/{train,val}, labels/{train,val}, data.yaml, manifest.csv |
| `bw_own_v3_review.zip` | 426 MB | flat `review/` folder (image + txt side by side, classes.txt, manifest.csv) for Roboflow / CVAT |

Counts (images; images with a ball pre-label; ball boxes):

| split | view | kind | images | with rim | with ball | ball boxes |
|---|---|---|---|---|---|---|
| train | centre | full | 500 | 500 | 127 | 128 |
| train | centre | rim crop | 500 | 500 | 23 | 23 |
| train | side | full | 500 | 500 | 198 | 198 |
| val | centre | full | 500 | 500 | 148 | 229 |
| val | centre | rim crop | 500 | 500 | 56 | 65 |
| val | side | full | 500 | 500 | 152 | 152 |

Notebooks (generators `ml/scripts/nbgen/make_09.py`, `make_10.py`): `ml/notebooks/09_autolabel.ipynb` (YOLO-World, prompt "basketball", merges suggestions into the
review zip) and `ml/notebooks/10_train_shot_v3.ipynb` (fine-tune, v1-vs-v3 table on public test and own validation, INT8 export). Syntax-checked only, **not run**.

## IMPORTANT caveat: the pre-labels are poor for the ball
They only repeat what the app's detector already found (score >= 0.5), so most visible balls have NO label (blurred ones, tiny centre ones), and some ball labels
are false (the fixed false "ball" above the rim in the side session). In a random sample of 24 pictures (contact sheet) about 10 balls were visible: **none had a
correct label**, and both ball labels in the sample were false. Rim labels were mostly right (one suspicious box on empty ground where the camera had moved).
Training on such data as it is would teach the model to ignore balls. So: review is required, or the notebook trains on unreviewed data in a safe mode
(frames without a ball label are left out of training, and the own-session recall is declared meaningless).

## Steps for the developer
1. Copy to Drive `MyDrive/BenchWarmer/datasets/`: `ml/data/bw_own_v3_review.zip` (426 MB). (`bw_own_v3.zip` is only needed if you want the ready-made split without review.)
2. Colab (T4) `09_autolabel`: Run all. It writes `bw_own_v3_auto/bw_own_v3_review_auto.zip` (app labels + extra ball suggestions with score >= 0.35; fixed false spots are dropped).
   Paste the step-5 table and say whether the red boxes in the sample sit on real balls.
3. Review: upload `bw_own_v3_review_auto.zip` to Roboflow or CVAT (YOLO format, classes ball, rim), delete wrong ball boxes, add missing ones (label blurred balls too; label only the ball),
   fix wrong rims. Start with the 2026-12-07 validation pictures (file names beginning `20261207_`) - about 1,500 images in total, so review what you can; the training
   notebook accepts partly reviewed data. Export YOLO format, keep the file names, put it on Drive as `datasets/bw_own_v3_reviewed.zip` (flat images + txt, or a `review/` folder).
4. Colab (T4) `10_train_shot_v3`: Run all (30-60 min). It uses the reviewed zip if present, else the auto zip, else the plain review zip (unreviewed = safe mode). Paste the step-5 table.
5. Claude: copy `yolo26n_320_ballrim_v3_int8.tflite` to `android/app/src/main/assets/` (the file name contains `ballrim`, so the app reads the ball/rim labels from it; check
   which detector is the default), benchmark FPS and heat, add it to `docs/benchmarks.md`, rerun `05_video_detections` and the replay tests (`ReplayTest` must stay 4/4;
   `RealLabelsReportTest` / `RealLabels1207ReportTest` shot verdicts must not get worse).

## Pass criteria
* Public test set: ball mAP50 >= 0.80 (v1: 0.832 FP32, 0.821 INT8), rim >= 0.98.
* Own validation session (2026-12-07, **reviewed** labels): ball recall clearly above v1's (the table prints both on the same pictures).
* On the phone: FPS unchanged from v1 (same network), replay accuracy not worse; ideally centre ball seen in more flight frames than the 34 % / 56 % (whole picture / rim crop) measured in 07.

## Not done / risks
* Not run in Colab. The YOLO-World prompt route and the fine-tune settings are untested; the ultralytics API calls follow notebooks 02 / 03 and the current docs.
* The 12-07 frames are used for validation only; once the model passes, retrain with them in the training set for the final model.
* The review is a lot of pictures; auto suggestions help but can be wrong (hands, shoes, wheels, the orange marker of other balls).
