# Datasets

Training data for the custom detector (Phase 2): v1 = `ball`, `rim`; **v2 = `ball`, `rim`, `person`**. Images are **not** in this repo;
`ml/notebooks/01_dataset.ipynb` downloads them from Roboflow Universe and stores the merged
dataset in Google Drive (`MyDrive/BenchWarmer/datasets/bw_ballrim_v1.zip`, v2: `bw_ballrimperson_v2.zip`).

## Sources and licences

| Dataset | Link | Licence | Classes used → ours |
|---|---|---|---|
| Basketball detection (computer-vision-d5fjh), v4 | [Roboflow Universe](https://universe.roboflow.com/computer-vision-d5fjh/basketball-detection-dn6fg) | *to confirm on the page* | `ball` → ball; `basket` → rim; `person` → person in v2 (dropped in v1) |
| Basketball Hoop, Ball and Player (personal-project-effcw), v1 | [Roboflow Universe](https://universe.roboflow.com/personal-project-effcw/basketball-hoop-ball-and-player-5axdt) | *to confirm on the page* | `ball` → ball; `hoop` → rim; `player` → person in v2 (dropped in v1); `3pt_area`, `court`, `number`, `paint` dropped |

**Rejected:** Basketball Shooting Robot (The University of Arizona, CC BY 4.0) – its only version (v1)
labels `rim` only; the balls in its images are unlabeled, which would teach the model that a ball
is background.

CC BY 4.0 requires attribution: keep this table (and `ATTRIBUTION.txt` inside the dataset zip)
up to date when sources change. Exact version numbers used are written to `ATTRIBUTION.txt`.

## Planned additions
- v3: the developer's own tripod footage (side/behind angle, own court and lighting), labelled
  semi-automatically (rim once per clip, ball and person pre-labelled, human review). People must
  be labelled too, otherwise they'd teach the model "person = background".

## Candidates found 2026-12-05 (NOT verified – licence, classes and camera angle must be checked before use)
Roboflow Universe pages return HTTP 403 to automated fetches, so everything below comes from search
snippets only. Check each page in a browser (or via the Roboflow API in Colab) before adding it to `01_dataset`.

| Dataset | What the snippet says | Use for | Caveat |
|---|---|---|---|
| [people_basketball_hoops (mytem)](https://universe.roboflow.com/mytem/people_basketball_hoops) | ~4,842 images; person / ball / hoop-type classes | detector (ball, rim, person) | angle, licence unknown |
| [YOLO_Valid_02 (lebronpose)](https://universe.roboflow.com/lebronpose/yolo_valid_02) | Ball, Hoop, person | detector | sibling dataset listed CC BY 4.0, this one not shown |
| [basketball-detections (UPC)](https://universe.roboflow.com/universitat-politcnica-de-catalunya/basketball-detections-hg4rv) | classes ball, made, rim, shot | detector + "made" frames | meaning of `made`/`shot` unknown |
| [ball_hoop (sandbox2)](https://universe.roboflow.com/sandbox2/ball_hoop-lxmsi), [basketball-game-detections (firsttime)](https://universe.roboflow.com/firsttime/basketball-game-detections) | Ball, FG Attempt, FG Made, Hoop, Player, Ref | detector, per-frame shot state | probably broadcast view |
| [BballShotDetectionData (dm-vision)](https://universe.roboflow.com/dm-vision/bballshotdetectiondata) | has a made-shot class (image counts inconsistent: 242 / ~809) | "made" frames | asks for citation |
| [made_basket](https://universe.roboflow.com/baskebtalldata/made_basket) | model trained on ~2,505 images | "made" frames | unknown |
| [hoop-shot-detection](https://universe.roboflow.com/baskettttttt/hoop-shot-detection) | 68 images, CC BY 4.0 | tiny | too small alone |
| [nbafootage](https://universe.roboflow.com/senior-design-project-j9gpp/nbafootage) | NBA frames from YouTube, "Made shot" class | – | broadcast, copyrighted footage: avoid |
| [Hugging Face yerx/bb](https://huggingface.co/datasets/yerx/bb) | 200 free-throw clips, 1.72 GB, label made/missed (43 made / 57 missed in the 100-row preview) | pretrain / test a make-miss model | no dataset card: licence, camera angle, labeller NOT stated; private experiments only |
| [SportsMOT](https://huggingface.co/datasets/MCG-NJU/SportsMOT) | 240 clips (basketball, football, volleyball), tracking boxes + IDs | person detection / tracking | CC BY-NC 4.0, no shot outcomes |
| [PL-NBA](https://arxiv.org/abs/2608.19646) | 11,000 NBA possession clips, 31,567 events | – | abstract doesn't mention made/missed; no dataset link found; NC licence per search snippet |
| DeepSportradar, NCAA Basketball (Ramanathan 2016) | ball 3D localisation / made-missed events in broadcast video | – | not verified (repo link 404; NCAA download not located) |

**Gaps (searched, nothing found):** open data filmed from a fixed amateur sideline / centre camera, and open
per-shot MAKE/MISS labels with the ball track. Public data can cover the detector; the make/miss model's
angle coverage must come from simulation (see CLAUDE.md plan item 7) plus a few short own sessions as a real test set.
