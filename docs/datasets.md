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
