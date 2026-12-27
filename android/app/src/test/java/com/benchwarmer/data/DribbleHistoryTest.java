package com.benchwarmer.data;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DribbleHistoryTest {

    @Test
    public void keepsTheNewestRoundsPerModeOldestFirst() {
        String text = "";
        for (int i = 1; i <= 25; i++) text = DribbleHistory.add(text, "TIMED", 60, i);
        text = DribbleHistory.add(text, "GAME", 0, 500);
        assertArrayEquals(new int[]{23, 24, 25}, DribbleHistory.counts(text, "TIMED", 60, 3));
        assertArrayEquals(new int[]{500}, DribbleHistory.counts(text, "GAME", 0, 6));
        assertEquals(DribbleHistory.KEEP, text.split(";").length);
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
