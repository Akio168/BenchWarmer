package com.benchwarmer.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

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

    private static final long DAY = 24L * 60 * 60 * 1000, NOW = 100 * DAY;

    private static SessionRecord session(long daysAgo, int makes, int attempts, SessionRecord.Spot... spots) {
        return new SessionRecord(NOW - daysAgo * DAY, 60, makes, attempts, 1, "sideline", "FIBA", "", Arrays.asList(spots));
    }

    @Test
    public void weeklyGoalCountsOnlyTheLastSevenDays() {
        List<WeeklyGoal> goals = WeeklyGoal.forPosition("", Arrays.asList(session(1, 3, 10), session(8, 3, 40)), NOW);
        assertEquals(1, goals.size());
        assertEquals(10, goals.get(0).done);
    }

    @Test
    public void eachPositionCountsItsOwnZones() {
        // metres from the basket: under it (paint), straight out beyond the arc (three), far to the side by the baseline (corner three)
        SessionRecord s = session(1, 2, 3, new SessionRecord.Spot(0, 1, true), new SessionRecord.Spot(0, 7.5, false),
                new SessionRecord.Spot(7.0, 0, true));
        List<SessionRecord> list = Arrays.asList(s);
        assertEquals(2, WeeklyGoal.forPosition("Guard", list, NOW).get(1).done);        // both threes
        assertEquals(1, WeeklyGoal.forPosition("Wing", list, NOW).get(1).done);         // the corner one
        assertEquals(1, WeeklyGoal.forPosition("Big", list, NOW).get(1).done);          // the paint one
    }

    @Test
    public void zoneGoalsSayWhenThereAreNoShotPositions() {
        List<WeeklyGoal> goals = WeeklyGoal.forPosition("Big", Arrays.asList(session(1, 5, 10)), NOW);
        assertTrue(goals.get(1).needsMap);
        assertFalse(goals.get(0).needsMap);
    }
}
