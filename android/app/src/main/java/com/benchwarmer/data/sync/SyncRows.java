package com.benchwarmer.data.sync;

import com.benchwarmer.data.DribbleHistory;
import com.benchwarmer.data.GameScoreStore;
import com.benchwarmer.data.PlayerProfile;
import com.benchwarmer.data.SessionRecord;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** Between the app's objects and the rows of backend/supabase/schema.sql. */
final class SyncRows {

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
}
