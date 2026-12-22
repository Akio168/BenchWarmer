# Court-session workflow (data routine)

After every court session the developer only: (1) pulls the files, (2) fills one review sheet. Everything else is one command per step.
All commands run from the repo root (`C:\Users\linsh\projects\BenchWarmer`); Python tools with `python -I`; adb is at `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`.

## Before the session
* Set the **camera position** in Settings (sideline / behind / centre) *before* the first shot; changing it starts a new recording. Two earlier recordings had the wrong tag (the registry overrides it).
* Tap **Start** and **wait for the long beep** before the first shot (shots during the countdown are not counted or recorded) and **End session** after the last one (nothing is counted or recorded outside that), keep the phone still, note your own **makes and attempts** (and write them down per recording: step 6).
* If you switch the detector / picture size mid-video the score card carries over but the app starts a NEW recording file (that happened on 12-13: the card showed 1/3 when the correct file began). Write down at what video time the right settings started.

## After the session
1. **Pull** the recordings (CSV + clean-picture folders) to the PC:
   `adb pull /sdcard/Android/data/com.benchwarmer/files/sessions test_videos\sessions_YYYY-MM-DD`
   Use the file with the most shots (the others are short set-up files). The recordings are small (a few MB per CSV): **back `test_videos/sessions_*` up to Drive** (`MyDrive/BenchWarmer/`), the labels refer to them by shot order and the CSVs are git-ignored. The clean-picture folders (`*_frames`, 100-450 MB) are only needed for detector training.
2. **Make the review sheet:**
   `python -I ml/scripts/make_review_sheet.py session_YYYYMMDD_HHMMSS [--video-offset 04:32] [--score-offset 1/3]`
   Writes `test_videos\review_sheets\<session>_to_label.csv` (one row per shot the app counted: time in the recording, time in your screen video, the score card as you see it, the app's verdict, reason, model probability).
   `--video-offset` = where this recording starts inside your screen video, `--score-offset` = score the card already showed when it started.
3. **You label it:** fill `YOUR_ANSWER` with `MAKE`, `MISS` or `NOT_A_SHOT` (the app counted an attempt but there was no shot) for every row and `YOUR_NOTE` if useful; keep the rows in order; save as csv or xlsx.
4. **Ingest the labels** (checks the sheet fits the recording: same number of shots, shot_no in order, only the three allowed answers):
   `python -I ml/scripts/ingest_labels.py <sheet.xlsx> --session session_YYYYMMDD_HHMMSS --view side --camera sideline --own-makes 38 --own-attempts 55 --notes "20 min sideline"`
   `--view` = `side` or `centre` (how the scoreboard groups sessions), `--camera` = the placement the replay must use (`sideline`, `behind`, `center`; NOT the possibly wrong tag in the recording), optional `--score-offset`, `--video-offset`, `--replace`.
   It writes `docs/labels/<session>_labels.csv` and a row in `docs/sessions_registry.csv` (both committed: small). Commit them.
5. **Scoreboard** (replays every registered session with the current rules and compares with all labels):
   `cd android` then `gradlew.bat testDebugUnitTest --tests "*ScoreboardReportTest" -i` (JAVA_HOME = `C:\Program Files\Android\Android Studio\jbr`); the table is printed and written to `ml/data/scoreboard.txt`.
   Compare settings without editing code: `-Dscore.cfg=throwCheck=false,rimRattleBounces=0` (any public `ShotConfig` field, comma separated, changes the "app" column), `-Dscore.only=12-13` (session name or date contains the text).
6. **Your own totals:** put your own makes and attempts for the recording in the registry columns `own_makes`, `own_attempts` (or pass `--own-makes/--own-attempts` to the ingest step). The scoreboard then shows "attempts found" = real shots the app counted / your attempts. The sheet only lists attempts the app counted, so without your total a shot the app never noticed stays invisible. Old sessions have no totals (blank).

## Retraining the make/miss model
`gradlew.bat testDebugUnitTest --tests "*RealFeatureExportTest"` writes `ml/data/features_real.csv` from the registry (all labelled sessions, current rules, one row per real shot),
then `python -I ml/scripts/train_makemiss_real.py` judges models ONLY on whole held-out sessions / days (leave-one-session-out and train-one-day-test-the-other; never a random split).
A model replaces the current one only if it beats the rules AND the current model on held-out sessions in the view where it will be used; the app keeps using the rules + sim-trained model until then (see `docs/makemiss_model.md`).

## The shadow make/miss model (added 2026-12-14)
The app computes a SECOND make/miss probability with a model trained on all real shots registered up to 2026-12-13 (`MakeMissModelRealData`) and writes it on every `#shot` line as `,model2=0.873`
(after `,model=` of the sim-trained one). It never changes a verdict. The scoreboard column `real*` shows it alone (>= 0.5): on the old sessions it is IN-SAMPLE (meaningless); **on the next session you ingest it is the true test**
(real* vs app vs rules vs sim on shots it has never seen). Adopt it only if it beats the app there and the held-out tables in `docs/makemiss_model.md` do not contradict it (centre: it must not be worse than the rules).
After ingesting a new session, retrain with the commands below; the new model replaces `MakeMissModelRealData.java` (`train_makemiss_real.py --out ...`).

## Column meanings of the scoreboard
`events` attempts the app counted; `real` labelled MAKE/MISS shots; `found` real shots the app counted as an attempt; `lost` real shots it never counted; `notshot` "not a shot" attempts still counted (`nsMk` of them counted as a make);
`app` / `rules` / `sim` = verdicts right of the found real shots (current app, rules alone with model overrule and rim-rattle off, sim-trained model alone; a shot a variant does not find counts as wrong);
`fMake` / `fMiss` = wrong verdicts of the app (real miss called make / real make called miss); `own att / att found` = your own attempt total and found / own.

## Files
| file | what |
|---|---|
| `docs/sessions_registry.csv` | one row per labelled session: date, view, replay camera, width, csv path, label file, score/video offsets, own totals, notes |
| `docs/labels/<session>_labels.csv` | `shot_no, truth, note` (shot_no = order of the phone's `#shot` lines) |
| `ml/scripts/make_review_sheet.py`, `ingest_labels.py`, `sessions_lib.py` | the two tools and their helpers |
| `ScoreboardReportTest`, `RealFeatureExportTest`, `SessionRegistry` (test sources) | scoreboard, training table, registry reader + replay |
| `docs/real_session_labels_2026-12-05.csv` | the original 12-05 labels keyed by attempt time (kept as the source of the first backfill) |
