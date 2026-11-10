# BenchWarmer

On-device basketball training app for Android. All computer vision runs locally on the phone (no server):

- **Shot tracker**: live make/miss detection and accuracy
- **Shot map**: half-court chart of where each shot was taken
- **Dribble trainer**: touch on-screen targets while keeping the dribble alive

Target device: Redmi Note 13 4G (Snapdragon 685).

## Repository layout

| Folder | Contents |
|---|---|
| `android/` | Android Studio project (Java) |
| `ml/` | Colab notebooks and scripts for training the ball/rim detector |
| `docs/` | Decisions, benchmark results, calibration notes |

Datasets and model weights are stored in Google Drive and are not committed.

## Status

Phase 0: setup.
