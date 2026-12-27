# Stage 1 review: from "works for me" to "works for other people"

2026-12-27. Research only, no code changed. **Your job:** answer the three questions at the end.

## What is in the way today (checked in this project)

| Problem | Evidence |
|---|---|
| Records everyone by default, and the recordings pile up | `RECORD_SESSIONS = true`; 3.2 GB of sessions on your phone; deleting a session in History removes the history entry, not its recording |
| Big download | the debug APK is 151 MB; several model files in it are not used in normal play |
| Needs you to know the set-up | camera position, height (170 cm), calibration and lighting all change the accuracy |
| Accuracy is proven for one player | about 90 % on your sideline sessions, about 74 % from the centre; misses in poor light and against white walls |
| Model licence | the Ultralytics weights are AGPL-3.0: sharing the app means sharing its complete source under AGPL, or buying a licence |

One strength to keep: the app has no internet permission, so nothing can leave the phone.

## What comparable apps and research say
- HomeCourt has drills, challenges and leaderboards. User complaints found: missed shots, overheating, videos saved with no way to stop it, paid features, repetitive drills.
- Goals work when they are moderately hard; very easy or very hard ones work much less. Feeling capable and in control matters too. (Mostly observational studies.)
- Google Play: a new personal account needs a closed test with 12 testers for 14 days before release.

## Proposed stages (each ends with screenshots, a short checklist and your yes or no)

| Stage | What you get | You judge |
|---|---|---|
| 2. Safe to hand over | recording off unless switched on; storage screen with delete; smaller release build; a first-run set-up guide that checks the rim and the light | can a friend set it up without you? |
| 3. Coach, not counter | drills by spot ("5 makes from each corner"); goals that adjust to your last weeks; after a session, replay your misses and correct a wrong verdict there | does it make you want another session? |
| 4. Play with others | a shareable result card; challenge a friend with a code, no server | would you send it to someone? |
| 5. Release | licence decision, privacy page, closed test | ship or not |

Why this order: handing the app to people before stage 2 means recording them without asking. Stage 3 is the most interactive part; it can go first if the app stays yours only.

Left out on purpose: accounts, online leaderboards and cloud sync (they break "everything on the phone"), and AI form coaching (not feasible to do well at this phone's speed).

## Your three questions
1. Who is it for: friends you send the app to, or the Play Store?
2. Open source (AGPL), or might it ever be paid or closed?
3. Start with stage 2 (safe to hand over) or stage 3 (coaching)?

My recommendation: friends first, open source, stage 2 then 3.

## Sources
- https://apps.apple.com/us/app/homecourt-basketball-training/id1258520424
- https://justuseapp.com/en/app/1258520424/homecourt-basketball-training/reviews
- https://www.ultralytics.com/license
- https://www.uts.edu.au/news/2026/03/goal-setting-apps-can-backfire-if-goals-are-too-easy--or-too-hard
- https://www.psu.edu/news/research/story/pumping-fitness-app-features-may-add-muscle-workout-commitment
- https://toimi.pro/blog/google-play-12-testers-closed-testing/ (third party; confirm in Play Console help)
