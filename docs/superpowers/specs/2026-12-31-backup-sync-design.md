# Backup and sync (step 1 of going online)

Date: 2026-12-31. Status: design approved in chat; this spec waits for the developer's review.

Order of the online work: **1. backup and sync** (this spec), 2. friends and leaderboards, 3. coach or team sharing. Each gets its own design.

## Goal

A player's history survives a lost or new phone. The app works exactly as today without an account or internet; detection stays on the phone.

## Scope

| Backed up | Stays on the phone only |
|---|---|
| Shooting sessions (date, duration, makes, attempts, streak, camera, court, shot positions) | Videos, pictures, recordings (CSV and frames) |
| Dribble rounds (mode, length, count, date) | The `recording` file name of a session |
| Player card; best scores (Stars, 30 s, 60 s, 3-Point) | App settings, court calibration |

Not in this step: friends, leaderboards, coach access, password reset, deleting the account from the app (use the Supabase dashboard).

## Service

Supabase free plan: Auth (email and password) and its REST Data API, called from Java with `HttpURLConnection` and Android's `org.json`. **No new library.** New permission: `INTERNET`.

Known limits:
- Free projects pause after about a week without use and have no automatic backups (third-party sources; check the pricing page when creating the project). While paused, uploads wait.
- Supabase's built-in email reaches only members of the project's own team, 2 per hour. Enough for the developer's own account. **Custom SMTP is needed before anyone else can sign up (so before step 2).** "Confirm email" stays on.

Configuration: project URL and **publishable** key in `local.properties`, read into `BuildConfig` (not committed). A secret key never goes into the app or the repo. A build without the two values hides the account screen.

## Data

SQL and security rules are committed in `backend/supabase/schema.sql` and run by the developer in the Supabase SQL editor.

| Table | Key | Columns |
|---|---|---|
| `sessions` | `user_id, started_at` (ms) | `duration_sec, makes, attempts, best_streak, camera, court, spots` (JSON), `updated_at, deleted_at` |
| `dribble_rounds` | `user_id, id` (UUID made on the phone) | `played_at` (may be empty), `mode, seconds, count` |
| `player` | `user_id` | `name, number, position, height_cm, best_stars, best_30, best_60, best_contest, updated_at` |

- Row level security on every table: select, insert, update, delete only where `user_id = auth.uid()`.
- New tables are not exposed to the Data API by themselves: grant them to `authenticated` only, nothing to `anon`.
- Uploads are upserts on the key, so a retry can't create duplicates.

## Sync rules

- **When:** app opened, after End, after a dribble round, and a **Back up now** button. Always on a background thread; never while a session or round is running. No WorkManager.
- **Sessions:** `SessionRecord` gets an `updated` time (old files: `updated` = `started`). The newer `updated` wins.
- **Deletes:** the phone keeps a list of deletions not yet sent; the server row gets `deleted_at` and its spots are cleared. A delete beats an edit. This includes the automatic removal when a session drops to zero shots.
- **Download:** never blanks a session's local `recording` name, so its picture stays.
- **Dribble rounds:** the stored line gains date and ID; the reader accepts old three-field lines, which get an ID once and no date. The kept history grows from 20 to 500 rounds so nothing is dropped before upload.
- **Best scores:** the higher value wins.
- **Player card:** the newer `updated_at` wins.
- **What has been sent** is kept in a small state file next to the history. Losing it only means uploading again.
- **Demo and made-up data** is never uploaded.

## Accounts

- A **Back up** row in app settings opens: sign in, create account, last backup time, Back up now, sign out.
- First sign-in uploads the history already on the phone.
- Signing out keeps the data on the phone.
- If a different account signs in than the one this phone backed up to, the app asks before doing anything: add this phone's history to the new account, or cancel.
- The password is never stored. Access and refresh tokens are kept in private storage; the refresh token is replaced every time it is used, with one refresh at a time.

## Android's own backup

`allowBackup` is on and the rule files are empty samples, so Android may copy app files to the user's Google account. Change the rules to **exclude the sign-in tokens and the recordings folder**.

## Code layout

- `data/sync/` plain Java: what to upload, download and delete (`SyncPlanner`), and the state file. Unit-tested.
- `data/sync/SupabaseClient`: HTTP and JSON only.
- One account screen. CLAUDE.md is updated: online backup is optional; inference stays on the phone.

## Errors

No internet, paused project or server error: keep everything, try again next time, show "Not backed up yet" on the account screen. Expired sign-in: ask to sign in again. Nothing ever blocks or interrupts training.

## Testing

- JUnit: planner (new, changed, deleted, both sides changed, repeated run), dribble line old and new, record with and without `updated`.
- First task against the real project: check sign-in, `grant_type=refresh_token` and upsert with `Prefer: resolution=merge-duplicates` by hand before writing the client.
- Security check: a second user (made in the dashboard) and a signed-out request can't read or change the first user's rows.
- On the phone: back up, clear a test copy of the history, restore; airplane mode; delete a session and sync twice.

## The developer does

Create the Supabase account and project, run `schema.sql`, put the URL and publishable key in `local.properties`, type the app password.
