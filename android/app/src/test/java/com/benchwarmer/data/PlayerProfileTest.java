package com.benchwarmer.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

public class PlayerProfileTest {

    @Test
    public void wrongValuesCountAsNotGiven() {
        PlayerProfile p = new PlayerProfile("  ", 120, "Coach", 17);
        assertTrue(p.isEmpty());
        assertEquals("", p.detail());
    }

    @Test
    public void detailLeavesOutWhatIsMissing() {
        assertEquals("Wing \u00B7 178 cm", new PlayerProfile("A", 7, "Wing", 178).detail());
        assertEquals("Big", new PlayerProfile("", -1, "Big", 0).detail());
        assertEquals("178 cm", new PlayerProfile("", -1, "", 178).detail());
        assertEquals(-1, PlayerProfile.parse("", -1));
        assertEquals(0, PlayerProfile.parse(" 0 ", -1));
    }

    @Test
    public void weeklyGoalCountsOnlyTheLastSevenDays() {
        long day = 24L * 60 * 60 * 1000, now = 100 * day;
        SessionRecord recent = new SessionRecord(now - day, 60, 3, 10, 1, "sideline", "FIBA", "", new ArrayList<>());
        SessionRecord old = new SessionRecord(now - 8 * day, 60, 3, 40, 1, "sideline", "FIBA", "", new ArrayList<>());
        assertEquals(10, WeeklyGoal.shotsThisWeek(Arrays.asList(recent, old), now));
    }
}
