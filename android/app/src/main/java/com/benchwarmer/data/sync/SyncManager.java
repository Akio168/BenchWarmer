package com.benchwarmer.data.sync;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.benchwarmer.data.DribbleHistory;
import com.benchwarmer.data.GameScoreStore;
import com.benchwarmer.data.HistoryStore;
import com.benchwarmer.data.PlayerProfile;
import com.benchwarmer.data.PlayerStore;
import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.ui.HistoryRows;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs a sync on its own thread: one at a time, so also only one token refresh at a time. */
public final class SyncManager {

    public interface Done {
        /** On the main thread. {@code error} is "" when it worked; {@code changed} = this phone received something. */
        void done(String error, boolean changed);
    }

    private static final ExecutorService THREAD = Executors.newSingleThreadExecutor();
    private static volatile int dataVersion;      // goes up each time a sync brings something to this phone

    public static int dataVersion() {
        return dataVersion;
    }

    /** A message a player can act on. */
    public static String describe(Exception e) {
        if (e instanceof UnknownHostException || e instanceof ConnectException || e instanceof SocketTimeoutException) {
            return "No internet connection";
        }
        return e.getMessage() == null ? "Could not reach the backup" : e.getMessage();
    }

    /** For the account screen's network calls, so they queue behind a running sync. */
    public static void execute(Runnable work) {
        THREAD.execute(work);
    }

    /** Does nothing (and reports nothing) without a configured project or a signed-in account. */
    public static void run(Context context, Done done) {
        Context app = context.getApplicationContext();
        if (!SupabaseConfig.available() || !new Account(app).signedIn()) return;
        THREAD.execute(() -> {
            String error = "";
            boolean changed = false;
            try {
                changed = syncNow(app);
            } catch (IOException | JSONException | RuntimeException e) {       // a backup must never crash the app
                error = describe(e);
                Log.w("Backup", "sync failed", e);
            }
            if (changed) dataVersion++;
            String message = error;
            boolean got = changed;
            new Handler(Looper.getMainLooper()).post(() -> done.done(message, got));
        });
    }

    static boolean syncNow(Context context) throws IOException, JSONException {
        Account account = new Account(context);
        if (!account.signedIn() || !account.userId().equals(account.backupUser())) return false;     // the account screen asks first
        SupabaseClient client = new SupabaseClient(account);
        HistoryStore history = HistoryRows.store(context);

        List<SyncPlanner.Remote> remote = new ArrayList<>();
        JSONArray rows = client.select("sessions", "started_at");
        for (int i = 0; i < rows.length(); i++) remote.add(SyncRows.session(rows.getJSONObject(i)));
        Set<Long> deleted = history.deleted();
        SyncPlanner.Plan plan = SyncPlanner.sessions(history.list(), deleted, remote);

        boolean changed = !plan.save.isEmpty() || !plan.removeLocal.isEmpty();       // did this phone get something new?
        for (SessionRecord s : plan.save) history.save(s);
        for (long id : plan.removeLocal) history.removeSynced(id);
        JSONArray up = new JSONArray();
        for (SessionRecord s : plan.upload) up.put(SyncRows.row(s));
        for (long id : plan.sendDeletes) up.put(SyncRows.deletion(id));
        client.upsert("sessions", "user_id,started_at", up);
        for (long id : deleted) history.forgetDeleted(id);              // sent, or never was on the server

        GameScoreStore scores = new GameScoreStore(context);
        List<DribbleHistory.Round> mine = DribbleHistory.rounds(scores.roundsText());
        List<DribbleHistory.Round> theirs = SyncRows.rounds(client.select("dribble_rounds", "id"));
        JSONArray newRounds = new JSONArray();
        for (DribbleHistory.Round r : SyncPlanner.missingFrom(theirs, mine)) newRounds.put(SyncRows.row(r));
        client.upsert("dribble_rounds", "user_id,id", newRounds);
        String before = scores.roundsText();                // read again: a round may have finished meanwhile
        List<DribbleHistory.Round> merged = DribbleHistory.rounds(before);
        merged.addAll(SyncPlanner.missingFrom(merged, theirs));
        Collections.sort(merged, (a, b) -> Long.compare(a.playedAt, b.playedAt));
        String after = DribbleHistory.text(merged);
        if (!after.equals(before)) {
            changed = true;
            scores.saveRoundsText(after);
        }

        PlayerStore players = new PlayerStore(context);
        JSONArray cards = client.select("player", "user_id");
        if (cards.length() > 0) {
            JSONObject c = cards.getJSONObject(0);
            changed |= scores.raiseBests(c.getInt("best_stars"), c.getInt("best_30"), c.getInt("best_60"), c.getInt("best_contest"));
            // An empty card here never overwrites the backed-up one (a new phone).
            PlayerProfile theirCard = SyncRows.player(c);
            if (!theirCard.isEmpty() && (c.getLong("updated_at") > players.updated() || players.load().isEmpty())) {
                players.save(theirCard, c.getLong("updated_at"));
                changed = true;
            }
        }
        client.upsert("player", "user_id", new JSONArray().put(SyncRows.row(players.load(), players.updated(), scores)));
        account.setLastBackup(System.currentTimeMillis());
        return changed;
    }
}
