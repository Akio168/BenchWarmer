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
