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
