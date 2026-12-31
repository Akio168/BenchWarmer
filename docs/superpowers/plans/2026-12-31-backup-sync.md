# Backup and Sync Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Optional sign-in that backs up shooting sessions, dribble rounds, the player card and best scores to Supabase and restores them on a new phone.

**Architecture:** Each sync downloads the account's rows, compares them with the phone's data in a plain-Java planner, then applies the differences on both sides. HTTP and JSON live in one small client. The app works unchanged without an account, a network or a configured project.

**Tech Stack:** Java 11, `HttpURLConnection`, Android's `org.json`, Supabase Auth + Data REST API, JUnit 4. No new library.

**Spec:** `docs/superpowers/specs/2026-12-31-backup-sync-design.md`

## Global Constraints

- Java only in app source. No new dependency.
- Inference stays on the phone; no network is needed to play.
- Only the **publishable** key goes in the app, via `local.properties`. Never a secret key. Nothing from `local.properties` is committed.
- Never upload videos, pictures, recordings or a session's `recording` file name.
- Network work runs on one background thread; never on the UI thread.
- Commit messages carry **no** Claude co-author line. Stage files by path.
- Build and test from `android/`: `JAVA_HOME="C:/Program Files/Android/Android Studio/jbr" ./gradlew.bat testDebugUnitTest installDebug`
- After installing, launch each changed screen: build and tests don't catch layout crashes.

**One difference from the spec:** there is no separate "what was sent" state file. Comparing with the downloaded rows gives the same result with less to go wrong. The phone only remembers which account it backs up to.

Paths below are relative to `android/app/src/`. `J` = `main/java/com/benchwarmer`, `T` = `test/java/com/benchwarmer`.

---

### Task 1: Sessions remember when they changed, and what was deleted

**Files:** Modify `J/data/SessionRecord.java`, `J/data/HistoryStore.java`, `J/ml/VisionPipeline.java` (the `new SessionRecord(` call, ~line 856). Test `T/data/HistoryStoreTest.java`.

**Produces:** `SessionRecord.updatedAtMillis`; a 10-argument constructor (old arguments + `long updated`); `HistoryStore.deleted(): Set<Long>`, `forgetDeleted(long)`, `removeSynced(long)`.

- [ ] **Step 1: Add failing tests** to `HistoryStoreTest`:

```java
@Test
public void updatedTimeSurvivesAndOldFilesFallBackToTheStartTime() {
    SessionRecord r = new SessionRecord(1000, 1, 1, 2, 1, "sideline", "FIBA", "", new ArrayList<>(), 5000);
    assertEquals(5000, SessionRecord.fromText(r.toText()).updatedAtMillis);
    assertEquals(1000, SessionRecord.fromText("v1\nstarted=1000\nmakes=1\nattempts=2\n").updatedAtMillis);
}

@Test
public void deletionsAreRememberedUntilForgotten() throws Exception {
    HistoryStore store = new HistoryStore(folder.getRoot());
    store.save(record(1000, 1, 2));
    store.delete(1000);
    assertTrue(store.deleted().contains(1000L));
    store.save(record(1000, 1, 3));                 // the session got shots again
    assertFalse(store.deleted().contains(1000L));
    store.removeSynced(1000);                       // deleted on the server: nothing to send back
    assertTrue(store.deleted().isEmpty());
    assertTrue(store.list().isEmpty());
}
```

- [ ] **Step 2:** Run `testDebugUnitTest`. Expected: compile errors (`updatedAtMillis`, `deleted`).
- [ ] **Step 3: Implement.** In `SessionRecord`: add the field, keep the old constructor as `this(..., spots, startedAtMillis)`, add the 10-argument one; write `updated=` in `toText()`; in `fromText` start with `long updated = -1`, add `case "updated": updated = Long.parseLong(value); break;` and pass `updated < 0 ? started : updated`. In `VisionPipeline` pass `System.currentTimeMillis()` as the last argument. In `HistoryStore`:

```java
private static final String DELETED = "deleted.txt";      // one start time per line: deletions not yet sent

public Set<Long> deleted() {
    synchronized (HistoryStore.class) {
        Set<Long> out = new HashSet<>();
        File f = new File(dir, DELETED);
        if (!f.exists()) return out;
        try {
            for (String line : read(f).split("\n")) if (!line.trim().isEmpty()) out.add(Long.parseLong(line.trim()));
        } catch (IOException | NumberFormatException e) {
            // damaged list: at worst a deleted session comes back once
        }
        return out;
    }
}

public void forgetDeleted(long started) { setDeleted(started, false); }

/** Removes a session that was deleted on the server: nothing to send back. */
public void removeSynced(long started) {
    delete(started);
    forgetDeleted(started);
}

private void setDeleted(long started, boolean gone) {
    synchronized (HistoryStore.class) {
        Set<Long> all = deleted();
        if (!(gone ? all.add(started) : all.remove(started))) return;
        StringBuilder sb = new StringBuilder();
        for (long v : all) sb.append(v).append('\n');
        try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(dir, DELETED)), StandardCharsets.UTF_8)) {
            w.write(sb.toString());
        } catch (IOException e) {
            // the folder can't be written: saving sessions will report that
        }
    }
}
```

`delete()` calls `setDeleted(started, true)` when the file existed; `save()` calls `forgetDeleted(r.startedAtMillis)` after a successful move.

- [ ] **Step 4:** Run tests. Expected: all pass.
- [ ] **Step 5:** Commit `History: record change time and pending deletions`.

---

### Task 2: Dribble rounds get a date and an ID

**Files:** Modify `J/data/DribbleHistory.java`, `J/data/GameScoreStore.java`. Test `T/data/DribbleHistoryTest.java`.

**Produces:** `DribbleHistory.Round{String mode; int seconds, count; long playedAt; String id}`; `rounds(String): List<Round>`; `text(List<Round>): String`; `add(history, mode, seconds, count, playedAt, id)`; `KEEP = 500`.

- [ ] **Step 1:** Replace the first test and add one:

```java
@Test
public void keepsTheNewestRoundsPerModeOldestFirst() {
    String text = "";
    for (int i = 1; i <= DribbleHistory.KEEP + 5; i++) text = DribbleHistory.add(text, "TIMED", 60, i, i, "id" + i);
    assertArrayEquals(new int[]{503, 504, 505}, DribbleHistory.counts(text, "TIMED", 60, 3));
    assertEquals(DribbleHistory.KEEP, text.split(";").length);
}

@Test
public void oldThreeFieldRoundsStillCountAndGetAnIdOnce() {
    List<DribbleHistory.Round> rounds = DribbleHistory.rounds("TIMED,30,7;");
    assertEquals(0, rounds.get(0).playedAt);
    String upgraded = DribbleHistory.text(rounds);
    assertEquals(rounds.get(0).id, DribbleHistory.rounds(upgraded).get(0).id);
    assertArrayEquals(new int[]{7}, DribbleHistory.counts(upgraded, "TIMED", 30, 6));
}
```

- [ ] **Step 2:** Run tests. Expected: compile errors.
- [ ] **Step 3: Implement:**

```java
public static final int KEEP = 500;

public static final class Round {
    public final String mode, id;
    public final int seconds, count;
    public final long playedAt;                       // 0 = from before dates were kept

    public Round(String mode, int seconds, int count, long playedAt, String id) {
        this.mode = mode; this.seconds = seconds; this.count = count; this.playedAt = playedAt; this.id = id;
    }
}

/** Every readable round, oldest first. A three-field (old) entry gets a new ID here: save text() to keep it. */
public static List<Round> rounds(String history) {
    List<Round> out = new ArrayList<>();
    for (String entry : history.split(";")) {
        String[] p = entry.split(",");
        if (p.length != 3 && p.length != 5) continue;
        try {
            out.add(new Round(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                    p.length == 5 ? Long.parseLong(p[3]) : 0, p.length == 5 ? p[4] : UUID.randomUUID().toString()));
        } catch (NumberFormatException ignored) {
            // a damaged entry: skip it
        }
    }
    return out;
}

public static String text(List<Round> rounds) {
    StringBuilder sb = new StringBuilder();
    for (int i = Math.max(0, rounds.size() - KEEP); i < rounds.size(); i++) {
        Round r = rounds.get(i);
        sb.append(r.mode).append(',').append(r.seconds).append(',').append(r.count).append(',')
          .append(r.playedAt).append(',').append(r.id).append(';');
    }
    return sb.toString();
}

public static String add(String history, String mode, int seconds, int count, long playedAt, String id) {
    List<Round> all = rounds(history);
    all.add(new Round(mode, seconds, count, playedAt, id));
    return text(all);
}
```

In `counts()` change the length test to `(p.length != 3 && p.length != 5)`. In `GameScoreStore.addRound` pass `System.currentTimeMillis(), UUID.randomUUID().toString()`, and add:

```java
public String roundsText() {
    String raw = prefs.getString("rounds", "");
    String upgraded = DribbleHistory.text(DribbleHistory.rounds(raw));       // gives old rounds their ID once
    if (!upgraded.equals(raw)) prefs.edit().putString("rounds", upgraded).apply();
    return upgraded;
}

public void saveRoundsText(String text) { prefs.edit().putString("rounds", text).apply(); }
```

- [ ] **Step 4:** Run tests. Expected: all pass. **Step 5:** Commit `Dribble rounds keep a date and an ID`.

---

### Task 3: Server side, configuration, and a hand check

**Files:** Create `backend/supabase/schema.sql` (repo root), `J/data/sync/SupabaseConfig.java`. Modify `android/app/build.gradle.kts`, `main/AndroidManifest.xml`, `main/res/xml/backup_rules.xml`, `main/res/xml/data_extraction_rules.xml`.

**Produces:** `SupabaseConfig.URL`, `SupabaseConfig.KEY`, `SupabaseConfig.available()`.

- [ ] **Step 1: Write `schema.sql`:**

```sql
create table sessions (
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  started_at bigint not null,
  duration_sec real not null default 0,
  makes int not null default 0,
  attempts int not null default 0,
  best_streak int not null default 0,
  camera text not null default '',
  court text not null default '',
  spots jsonb not null default '[]',
  updated_at bigint not null default 0,
  deleted_at bigint,
  primary key (user_id, started_at)
);
create table dribble_rounds (
  user_id uuid not null default auth.uid() references auth.users on delete cascade,
  id uuid not null,
  played_at bigint not null default 0,
  mode text not null,
  seconds int not null,
  count int not null,
  primary key (user_id, id)
);
create table player (
  user_id uuid primary key default auth.uid() references auth.users on delete cascade,
  name text not null default '', number int not null default -1,
  position text not null default '', height_cm int not null default 0,
  best_stars int not null default 0, best_30 int not null default 0,
  best_60 int not null default 0, best_contest int not null default 0,
  updated_at bigint not null default 0
);

alter table sessions enable row level security;
alter table dribble_rounds enable row level security;
alter table player enable row level security;

create policy "own sessions" on sessions for all to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "own rounds" on dribble_rounds for all to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "own player" on player for all to authenticated
  using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);

revoke all on sessions, dribble_rounds, player from anon;
grant select, insert, update, delete on sessions, dribble_rounds, player to authenticated;
```

- [ ] **Step 2: Developer:** create the Supabase account and project, run the file in the SQL editor, keep "Confirm email" on, add to `android/local.properties`:

```
supabase.url=https://YOURPROJECT.supabase.co
supabase.key=sb_publishable_...
```

- [ ] **Step 3: Build config.** At the top of `build.gradle.kts`:

```kotlin
// import java.util.Properties at the very top of the file
val local = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
```

inside `android { }`: `buildFeatures { buildConfig = true }`; inside `defaultConfig { }`:

```kotlin
buildConfigField("String", "SUPABASE_URL", "\"${local.getProperty("supabase.url", "")}\"")
buildConfigField("String", "SUPABASE_KEY", "\"${local.getProperty("supabase.key", "")}\"")
```

`SupabaseConfig.java`:

```java
package com.benchwarmer.data.sync;

import com.benchwarmer.BuildConfig;

/** The project to back up to, from local.properties. Empty in a build without it: the app then stays offline. */
public final class SupabaseConfig {
    public static final String URL = BuildConfig.SUPABASE_URL;
    public static final String KEY = BuildConfig.SUPABASE_KEY;

    public static boolean available() { return URL.startsWith("https://") && !KEY.isEmpty(); }
}
```

- [ ] **Step 4:** Manifest: `<uses-permission android:name="android.permission.INTERNET" />`. Replace the body of `backup_rules.xml` with:

```xml
<full-backup-content>
    <exclude domain="sharedpref" path="account.xml" />
    <exclude domain="external" path="sessions" />
</full-backup-content>
```

and `data_extraction_rules.xml` with the same two excludes inside both `<cloud-backup>` and `<device-transfer>`.

- [ ] **Step 5: Hand check** against the real project, before writing the client. With a user made in the dashboard: `POST /auth/v1/token?grant_type=password`, then `grant_type=refresh_token` with `{"refresh_token":"..."}`, then `POST /rest/v1/sessions?on_conflict=user_id,started_at` twice with `Prefer: resolution=merge-duplicates` (expect one row), then a `GET` with a second user (expect `[]`) and with no token (expect an error). The developer types the passwords into their own terminal.
- [ ] **Step 6:** Build. Commit `Supabase schema, config and backup exclusions` (not `local.properties`).

---

### Task 4: The planner

**Files:** Create `J/data/sync/SyncPlanner.java`. Test `T/data/sync/SyncPlannerTest.java`.

**Produces:** `SyncPlanner.Remote{SessionRecord record; boolean deleted}`; `SyncPlanner.Plan{List<SessionRecord> upload, save; List<Long> sendDeletes, removeLocal}`; `static Plan sessions(List<SessionRecord> local, Set<Long> deleted, List<Remote> remote)`; `static List<DribbleHistory.Round> missingFrom(List<Round> have, List<Round> other)`.

- [ ] **Step 1: Write the failing test:**

```java
package com.benchwarmer.data.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.data.SessionRecord;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class SyncPlannerTest {
    private static SessionRecord s(long started, long updated, String recording) {
        return new SessionRecord(started, 1, 1, 2, 1, "sideline", "FIBA", recording, new ArrayList<>(), updated);
    }
    private static SyncPlanner.Remote r(long started, long updated, boolean deleted) {
        return new SyncPlanner.Remote(s(started, updated, ""), deleted);
    }

    @Test
    public void newOnEitherSideIsCopiedAndTheNewerChangeWins() {
        SyncPlanner.Plan p = SyncPlanner.sessions(Arrays.asList(s(1, 1, ""), s(3, 9, ""), s(4, 2, "a.csv")),
                Collections.emptySet(), Arrays.asList(r(2, 2, false), r(3, 5, false), r(4, 8, false)));
        assertEquals(2, p.upload.size());                       // 1 is new, 3 is newer here
        assertEquals(2, p.save.size());                         // 2 is new, 4 is newer there
        assertEquals("a.csv", p.save.get(1).recording);         // the local picture link is kept
    }

    @Test
    public void deletingBeatsEditingOnBothSides() {
        SyncPlanner.Plan p = SyncPlanner.sessions(Collections.singletonList(s(2, 99, "")),
                Collections.singleton(1L), Arrays.asList(r(1, 50, false), r(2, 1, true)));
        assertEquals(Collections.singletonList(1L), p.sendDeletes);
        assertEquals(Collections.singletonList(2L), p.removeLocal);
        assertTrue(p.upload.isEmpty() && p.save.isEmpty());
    }

    @Test
    public void asecondRunDoesNothing() {
        SyncPlanner.Plan p = SyncPlanner.sessions(Collections.singletonList(s(1, 1, "")), Collections.emptySet(),
                Collections.singletonList(r(1, 1, false)));
        assertTrue(p.upload.isEmpty() && p.save.isEmpty() && p.sendDeletes.isEmpty() && p.removeLocal.isEmpty());
    }
}
```

- [ ] **Step 2:** Run. Expected: FAIL (no `SyncPlanner`).
- [ ] **Step 3: Implement:**

```java
package com.benchwarmer.data.sync;

import com.benchwarmer.data.DribbleHistory;
import com.benchwarmer.data.SessionRecord;
import java.util.*;

/** Decides what a sync has to copy or remove. Plain Java, no network. */
public final class SyncPlanner {

    public static final class Remote {
        public final SessionRecord record;
        public final boolean deleted;
        public Remote(SessionRecord record, boolean deleted) { this.record = record; this.deleted = deleted; }
    }

    public static final class Plan {
        public final List<SessionRecord> upload = new ArrayList<>(), save = new ArrayList<>();
        public final List<Long> sendDeletes = new ArrayList<>(), removeLocal = new ArrayList<>();
    }

    public static Plan sessions(List<SessionRecord> local, Set<Long> deleted, List<Remote> remote) {
        Plan plan = new Plan();
        Map<Long, SessionRecord> mine = new LinkedHashMap<>();
        for (SessionRecord s : local) mine.put(s.startedAtMillis, s);
        Set<Long> seen = new HashSet<>();
        for (Remote r : remote) {
            long id = r.record.startedAtMillis;
            seen.add(id);
            SessionRecord s = mine.get(id);
            if (r.deleted) {
                if (s != null) plan.removeLocal.add(id);
            } else if (deleted.contains(id)) {
                plan.sendDeletes.add(id);
            } else if (s == null) {
                plan.save.add(r.record);
            } else if (s.updatedAtMillis > r.record.updatedAtMillis) {
                plan.upload.add(s);
            } else if (s.updatedAtMillis < r.record.updatedAtMillis) {
                SessionRecord n = r.record;
                plan.save.add(new SessionRecord(id, n.durationSec, n.makes, n.attempts, n.bestStreak, n.camera, n.court,
                        s.recording, n.spots, n.updatedAtMillis));
            }
        }
        for (SessionRecord s : local) if (!seen.contains(s.startedAtMillis)) plan.upload.add(s);
        return plan;
    }

    /** The rounds of {@code other} that {@code have} doesn't contain. */
    public static List<DribbleHistory.Round> missingFrom(List<DribbleHistory.Round> have, List<DribbleHistory.Round> other) {
        Set<String> ids = new HashSet<>();
        for (DribbleHistory.Round r : have) ids.add(r.id);
        List<DribbleHistory.Round> out = new ArrayList<>();
        for (DribbleHistory.Round r : other) if (!ids.contains(r.id)) out.add(r);
        return out;
    }
}
```

- [ ] **Step 4:** Run. Expected: pass. **Step 5:** Commit `Sync planner`.

---

### Task 5: The client

**Files:** Create `J/data/sync/SupabaseClient.java`, `J/data/sync/Account.java`.

**Produces:** `Account(Context)`: `signedIn()`, `email()`, `userId()`, `backupUser()`, `setBackupUser(String)`, `lastBackup()`, `setLastBackup(long)`, `signOut()`, and for the client `save(access, refresh, expiresAtMillis, userId, email)`, `accessToken()`, `refreshToken()`, `expiresAt()`. `SupabaseClient(Account)`: `signIn(email, password)`, `signUp(email, password)`, `JSONArray select(table)`, `upsert(table, onConflict, JSONArray)`; all throw `IOException`, and `SupabaseClient.SignedOut extends IOException`.

- [ ] **Step 1: `Account`** keeps `access`, `refresh`, `expires`, `user`, `email`, `backup_user`, `last_backup` in SharedPreferences **`account`** (the name excluded in Task 3). `signOut()` removes the first five only. The password is never stored.
- [ ] **Step 2: `SupabaseClient`:**

```java
public final class SupabaseClient {

    /** The saved sign-in no longer works: the user has to type the password again. */
    public static final class SignedOut extends IOException {
        SignedOut() { super("Please sign in again"); }
    }

    private final Account account;

    public SupabaseClient(Account account) { this.account = account; }

    public void signIn(String email, String password) throws IOException {
        keep(json(call("POST", "/auth/v1/token?grant_type=password", null, null, credentials(email, password))));
    }

    /** The account works after the link in the confirmation email has been opened. */
    public void signUp(String email, String password) throws IOException {
        call("POST", "/auth/v1/signup", null, null, credentials(email, password));
    }

    public JSONArray select(String table) throws IOException {
        JSONArray all = new JSONArray();
        for (int from = 0; ; from += 1000) {
            String body = call("GET", "/rest/v1/" + table + "?select=*&limit=1000&offset=" + from, token(), null, null);
            try {
                JSONArray page = new JSONArray(body);
                for (int i = 0; i < page.length(); i++) all.put(page.get(i));
                if (page.length() < 1000) return all;
            } catch (JSONException e) { throw new IOException("unreadable answer", e); }
        }
    }

    public void upsert(String table, String onConflict, JSONArray rows) throws IOException {
        if (rows.length() == 0) return;
        call("POST", "/rest/v1/" + table + "?on_conflict=" + onConflict, token(),
                "resolution=merge-duplicates,return=minimal", rows.toString());
    }

    private String token() throws IOException {
        if (!account.signedIn()) throw new SignedOut();
        if (System.currentTimeMillis() > account.expiresAt() - 60_000) {
            try {
                keep(json(call("POST", "/auth/v1/token?grant_type=refresh_token", null, null,
                        new JSONObject().put("refresh_token", account.refreshToken()).toString())));
            } catch (JSONException e) {
                throw new IOException(e);
            } catch (HttpError e) {
                if (e.status == 400 || e.status == 401) { account.signOut(); throw new SignedOut(); }
                throw e;
            }
        }
        return account.accessToken();
    }

    private void keep(JSONObject a) throws IOException {
        try {
            JSONObject user = a.getJSONObject("user");
            account.save(a.getString("access_token"), a.getString("refresh_token"),
                    System.currentTimeMillis() + a.getLong("expires_in") * 1000, user.getString("id"), user.getString("email"));
        } catch (JSONException e) { throw new IOException("unreadable sign-in answer", e); }
    }

    private static String credentials(String email, String password) throws IOException {
        try {
            return new JSONObject().put("email", email).put("password", password).toString();
        } catch (JSONException e) { throw new IOException(e); }
    }

    private static JSONObject json(String body) throws IOException {
        try { return new JSONObject(body); } catch (JSONException e) { throw new IOException("unreadable answer", e); }
    }

    static final class HttpError extends IOException {
        final int status;
        HttpError(int status, String message) { super(message); this.status = status; }
    }

    private static String call(String method, String path, String token, String prefer, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(SupabaseConfig.URL + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(10_000);
            c.setReadTimeout(20_000);
            c.setRequestProperty("apikey", SupabaseConfig.KEY);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (prefer != null) c.setRequestProperty("Prefer", prefer);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int status = c.getResponseCode();
            InputStream in = status < 400 ? c.getInputStream() : c.getErrorStream();
            String text = in == null ? "" : readAll(in);
            if (status >= 400) throw new HttpError(status, errorText(text, status));
            return text;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream i = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            for (int n; (n = i.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private static String errorText(String body, int status) {
        try {
            JSONObject o = new JSONObject(body);
            for (String key : new String[]{"msg", "error_description", "message"}) if (o.has(key)) return o.getString(key);
        } catch (JSONException ignored) {
            // not JSON: the status is all there is
        }
        return "Server error " + status;
    }
}
```

- [ ] **Step 3:** Build. Commit `Supabase client`.

---

### Task 6: Put it together

**Files:** Create `J/data/sync/SyncManager.java`. Modify `J/data/PlayerStore.java`, `J/data/GameScoreStore.java`.

**Produces:** `SyncManager.run(Context, Consumer<String> done)` (static; runs on one shared single-thread executor; `done` gets `""` on success or a message, on the main thread; does nothing when not configured or signed out).

- [ ] **Step 1:** `PlayerStore.save` also writes `putLong("updated", System.currentTimeMillis())`; add `long updated()` and `save(PlayerProfile, long updated)` for downloads. `GameScoreStore`: add `void raiseBests(int stars, int b30, int b60, int contest)` writing each only when higher (`best_star_score`, `best_timed_30`, `best_timed_60`, `best_contest`).
- [ ] **Step 2: `SyncManager.syncNow`** (the body run on the executor):

```java
static void syncNow(Context context) throws IOException, JSONException {
    Account account = new Account(context);
    if (!account.userId().equals(account.backupUser())) return;     // the account screen asks first
    SupabaseClient client = new SupabaseClient(account);
    HistoryStore history = HistoryRows.store(context);

    List<SyncPlanner.Remote> remote = new ArrayList<>();
    JSONArray rows = client.select("sessions");
    for (int i = 0; i < rows.length(); i++) remote.add(SyncRows.session(rows.getJSONObject(i)));
    Set<Long> deleted = history.deleted();
    SyncPlanner.Plan plan = SyncPlanner.sessions(history.list(), deleted, remote);

    for (SessionRecord s : plan.save) history.save(s);
    for (long id : plan.removeLocal) history.removeSynced(id);
    JSONArray up = new JSONArray();
    for (SessionRecord s : plan.upload) up.put(SyncRows.row(s));
    for (long id : plan.sendDeletes) up.put(SyncRows.deletion(id));
    client.upsert("sessions", "user_id,started_at", up);
    for (long id : deleted) history.forgetDeleted(id);              // sent, or never was on the server

    GameScoreStore scores = new GameScoreStore(context);
    List<DribbleHistory.Round> mine = DribbleHistory.rounds(scores.roundsText());
    List<DribbleHistory.Round> theirs = SyncRows.rounds(client.select("dribble_rounds"));
    JSONArray newRounds = new JSONArray();
    for (DribbleHistory.Round r : SyncPlanner.missingFrom(theirs, mine)) newRounds.put(SyncRows.row(r));
    client.upsert("dribble_rounds", "user_id,id", newRounds);
    List<DribbleHistory.Round> fetched = SyncPlanner.missingFrom(mine, theirs);
    if (!fetched.isEmpty()) {
        mine.addAll(fetched);
        Collections.sort(mine, (a, b) -> Long.compare(a.playedAt, b.playedAt));
        scores.saveRoundsText(DribbleHistory.text(mine));
    }

    PlayerStore players = new PlayerStore(context);
    JSONArray cards = client.select("player");
    if (cards.length() > 0) {
        JSONObject c = cards.getJSONObject(0);
        scores.raiseBests(c.getInt("best_stars"), c.getInt("best_30"), c.getInt("best_60"), c.getInt("best_contest"));
        if (c.getLong("updated_at") > players.updated()) players.save(SyncRows.player(c), c.getLong("updated_at"));
    }
    client.upsert("player", "user_id", new JSONArray().put(SyncRows.row(players.load(), players.updated(), scores)));
    account.setLastBackup(System.currentTimeMillis());
}
```

- [ ] **Step 3:** Create `J/data/sync/SyncRows.java` with the conversions used above. Column names are those of `schema.sql`; `spots` is an array of `[x, y, made(0/1)]`:

```java
static SyncPlanner.Remote session(JSONObject o) throws JSONException {
    List<SessionRecord.Spot> spots = new ArrayList<>();
    JSONArray a = o.getJSONArray("spots");
    for (int i = 0; i < a.length(); i++) {
        JSONArray p = a.getJSONArray(i);
        spots.add(new SessionRecord.Spot(p.getDouble(0), p.getDouble(1), p.getInt(2) == 1));
    }
    SessionRecord r = new SessionRecord(o.getLong("started_at"), o.getDouble("duration_sec"), o.getInt("makes"),
            o.getInt("attempts"), o.getInt("best_streak"), o.getString("camera"), o.getString("court"), "", spots,
            o.getLong("updated_at"));
    return new SyncPlanner.Remote(r, !o.isNull("deleted_at"));
}

static JSONObject row(SessionRecord r) throws JSONException {
    JSONArray spots = new JSONArray();
    for (SessionRecord.Spot s : r.spots) spots.put(new JSONArray().put(s.x).put(s.y).put(s.made ? 1 : 0));
    return new JSONObject().put("started_at", r.startedAtMillis).put("duration_sec", r.durationSec).put("makes", r.makes)
            .put("attempts", r.attempts).put("best_streak", r.bestStreak).put("camera", r.camera).put("court", r.court)
            .put("spots", spots).put("updated_at", r.updatedAtMillis).put("deleted_at", JSONObject.NULL);
}

/** Same columns as row(): a bulk upsert needs that. The counts and spots are cleared. */
static JSONObject deletion(long started) throws JSONException {
    long now = System.currentTimeMillis();
    return new JSONObject().put("started_at", started).put("duration_sec", 0).put("makes", 0).put("attempts", 0)
            .put("best_streak", 0).put("camera", "").put("court", "").put("spots", new JSONArray())
            .put("updated_at", now).put("deleted_at", now);
}

static List<DribbleHistory.Round> rounds(JSONArray a) throws JSONException {
    List<DribbleHistory.Round> out = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
        JSONObject o = a.getJSONObject(i);
        out.add(new DribbleHistory.Round(o.getString("mode"), o.getInt("seconds"), o.getInt("count"),
                o.getLong("played_at"), o.getString("id")));
    }
    return out;
}

static JSONObject row(DribbleHistory.Round r) throws JSONException {
    return new JSONObject().put("id", r.id).put("played_at", r.playedAt).put("mode", r.mode)
            .put("seconds", r.seconds).put("count", r.count);
}

static PlayerProfile player(JSONObject o) throws JSONException {
    return new PlayerProfile(o.getString("name"), o.getInt("number"), o.getString("position"), o.getInt("height_cm"));
}

static JSONObject row(PlayerProfile p, long updated, GameScoreStore s) throws JSONException {
    return new JSONObject().put("name", p.name).put("number", p.number).put("position", p.position)
            .put("height_cm", p.heightCm).put("best_stars", s.best()).put("best_30", s.bestTimed(30))
            .put("best_60", s.bestTimed(60)).put("best_contest", s.bestContest()).put("updated_at", updated);
}
```

- [ ] **Step 4:** `run()` submits `syncNow` to `Executors.newSingleThreadExecutor()` (a `static final` field, so only one sync and one token refresh at a time), catches `IOException | JSONException`, and posts the message with `new Handler(Looper.getMainLooper())`.
- [ ] **Step 5:** Build, test. Commit `Sync manager`.

---

### Task 7: Account screen and triggers

**Files:** Create `J/AccountActivity.java`, `main/res/layout/activity_account.xml`. Modify `main/res/layout/dialog_hub_settings.xml`, `J/LaunchActivity.java`, `J/MainActivity.java`, `main/AndroidManifest.xml`.

- [ ] **Step 1: Layout:** a vertical `ScrollView` with 20dp padding: title "Back up" (`@style/CardTitle`), `TextView @+id/status` (`@style/CardNote`), a group `@+id/signInForm` (`EditText @+id/email` with `inputType="textEmailAddress"`, `EditText @+id/password` with `inputType="textPassword"`, buttons `@+id/signIn` "Sign in" and `@+id/signUp` "Create account", styles `PrimaryAction` / `TonalAction`), and a group `@+id/signedIn` (buttons `@+id/backUp` "Back up now", `@+id/signOut` "Sign out"). Root has `android:fitsSystemWindows="true"`.
- [ ] **Step 2: `AccountActivity`:** call `Appearance.matchSystemBars(this)` after `setContentView`. `show()` toggles the two groups and sets status to "Not signed in. Your history stays on this phone.", or "email · Backed up <date>" / "email · Not backed up yet". Sign in and Create account run on a background thread and report errors in `status`; after Create account say "Open the link in the email we sent, then sign in." (the link's page may not load; the account is still confirmed). After sign in: if `backupUser()` is empty, set it and sync; if it differs, `MaterialAlertDialogBuilder` "Add the history on this phone to this account?" with **Add** (set it, sync) and **Cancel** (`signOut()`). Back up now calls `SyncManager.run`. Sign out calls `account.signOut()`; phone data stays.
- [ ] **Step 3:** Add `<Button android:id="@+id/hubBackup" style="@style/SettingRow" android:text="Back up" />` to the settings sheet. In `showSettings()` hide it unless `SupabaseConfig.available()`; on tap dismiss and start `AccountActivity`. Declare the activity in the manifest (`screenOrientation="portrait"`).
- [ ] **Step 4: Triggers:** `LaunchActivity.onResume` calls `SyncManager.run(this, msg -> ...)` and redraws the history when `msg` is empty (skip for `ui_demo_history` / `ui_empty`). `MainActivity` calls it after End session. Redrawing must not call `run` again.
- [ ] **Step 5:** Install, open Home, settings and the account screen in light and dark, switch theme, check `adb logcat -b crash`. Commit `Back up screen`.

---

### Task 8: Prove it, then document

- [ ] With the developer's account: back up; check rows in the dashboard; no `recording` column, no file names.
- [ ] Airplane mode: the app works; status says it isn't backed up; turn it off, it catches up.
- [ ] Delete a session, sync twice: it stays gone and the row has `deleted_at`.
- [ ] Restore: copy the history first with `adb shell run-as com.benchwarmer cp -r files/history files/history_copy`, delete one session file (not through the app), sync, see it return. Remove the copy afterwards. Never `pm clear`.
- [ ] Second dashboard user: sees no rows of the first.
- [ ] Update `CLAUDE.md` (online backup is optional; inference stays on the phone; progress entry) and `README.md` (setup: project, `schema.sql`, `local.properties`). Commit, push.
