package com.benchwarmer.data;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

public class DribbleHistoryTest {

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

    @Test
    public void brokenEntriesAreSkipped() {
        assertArrayEquals(new int[]{7}, DribbleHistory.counts("nonsense;TIMED,30,x;TIMED,30,7;", "TIMED", 30, 6));
        assertArrayEquals(new int[0], DribbleHistory.counts("", "TIMED", 30, 6));
    }

    @Test
    public void theDrillChangesEveryDayAndRepeats() {
        assertEquals(Drill.forDay(0).title, Drill.forDay(Drill.count()).title);
        assertEquals(false, Drill.forDay(0).title.equals(Drill.forDay(1).title));
    }
}
