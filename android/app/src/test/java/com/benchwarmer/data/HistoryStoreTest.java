package com.benchwarmer.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class HistoryStoreTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private static SessionRecord record(long started, int makes, int attempts, SessionRecord.Spot... spots) {
        return new SessionRecord(started, 754.3, makes, attempts, 4, "sideline", "FIBA", "session_x.csv", Arrays.asList(spots));
    }

    @Test
    public void textRoundTripKeepsEverything() {
        SessionRecord r = record(1000, 7, 10, new SessionRecord.Spot(1.5, 4.25, true), new SessionRecord.Spot(-6.7, 0.1, false));
        SessionRecord back = SessionRecord.fromText(r.toText());
        assertEquals(1000, back.startedAtMillis);
        assertEquals(754.3, back.durationSec, 1e-6);
        assertEquals(7, back.makes);
        assertEquals(10, back.attempts);
        assertEquals(4, back.bestStreak);
        assertEquals("sideline", back.camera);
        assertEquals("FIBA", back.court);
        assertEquals("session_x.csv", back.recording);
        assertEquals(2, back.spots.size());
        assertEquals(-6.7, back.spots.get(1).x, 1e-6);
        assertTrue(back.spots.get(0).made);
        assertEquals(70.0, back.percent(), 1e-9);
    }

    @Test
    public void unreadableTextGivesNull() {
        assertNull(SessionRecord.fromText(null));
        assertNull(SessionRecord.fromText("hello"));
        assertNull(SessionRecord.fromText("v1\nstarted=abc\n"));
        assertNull(SessionRecord.fromText("v1\nstarted=5\n"));                       // no counts
        assertNull(SessionRecord.fromText("v1\nstarted=5\nmakes=1\nattempts=2\nspot=1\n"));
    }

    @Test
    public void listIsNewestFirst_andSavingAgainReplaces() throws IOException {
        HistoryStore store = new HistoryStore(folder.getRoot());
        store.save(record(100, 1, 2));
        store.save(record(300, 3, 4));
        store.save(record(200, 2, 3));
        store.save(record(300, 4, 5));                                               // same session, one more shot
        List<SessionRecord> all = store.list();
        assertEquals(3, all.size());
        assertEquals(300, all.get(0).startedAtMillis);
        assertEquals(5, all.get(0).attempts);
        assertEquals(100, all.get(2).startedAtMillis);
    }

    @Test
    public void sessionsWithoutShotsAreNotKept() throws IOException {
        HistoryStore store = new HistoryStore(folder.getRoot());
        store.save(record(100, 0, 0));
        assertEquals(0, store.list().size());
        store.save(record(100, 0, 1));
        store.save(record(100, 0, 0));                                               // the only shot was "not a shot"
        assertEquals(0, store.list().size());
    }

    @Test
    public void deleteRemovesOneSession_andBrokenFilesAreSkipped() throws IOException {
        HistoryStore store = new HistoryStore(folder.getRoot());
        store.save(record(100, 1, 2));
        store.save(record(200, 1, 2));
        try (FileWriter w = new FileWriter(new File(folder.getRoot(), "shots_999.txt"))) {
            w.write("half written");
        }
        store.delete(100);
        List<SessionRecord> all = store.list();
        assertEquals(1, all.size());
        assertEquals(200, all.get(0).startedAtMillis);
    }

    @Test
    public void missingFolderListsNothing() {
        assertEquals(0, new HistoryStore(new File(folder.getRoot(), "nope")).list().size());
        assertEquals(new ArrayList<SessionRecord>(), new HistoryStore(new File(folder.getRoot(), "nope")).list());
    }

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
}
