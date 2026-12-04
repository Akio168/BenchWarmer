package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Map;

public class ShotMapStatsTest {

    @Test
    public void countsPerZone() {
        ShotMapStats s = new ShotMapStats(new CourtModel(CourtModel.Type.FIBA));
        s.add(new ShotMapStats.Spot(0, 1, true));          // paint
        s.add(new ShotMapStats.Spot(0.5, 2, false));       // paint
        s.add(new ShotMapStats.Spot(4, 3, true));          // mid-range
        s.add(new ShotMapStats.Spot(0, 7.5, false));       // three
        s.add(new ShotMapStats.Spot(6.9, 0, true));        // corner three
        s.add(new ShotMapStats.Spot(20, 0, true));         // off court
        Map<CourtModel.Zone, ShotMapStats.ZoneCount> z = s.byZone();
        assertEquals(1, z.get(CourtModel.Zone.PAINT).makes);
        assertEquals(2, z.get(CourtModel.Zone.PAINT).attempts);
        assertEquals("1/2  50%", z.get(CourtModel.Zone.PAINT).text());
        assertEquals(1, z.get(CourtModel.Zone.MID_RANGE).attempts);
        assertEquals(1, z.get(CourtModel.Zone.THREE_POINT).attempts);
        assertEquals(1, z.get(CourtModel.Zone.CORNER_THREE).makes);
        assertEquals(1, z.get(CourtModel.Zone.OUTSIDE).attempts);
        assertEquals("-", new ShotMapStats(new CourtModel(CourtModel.Type.FIBA)).byZone().get(CourtModel.Zone.PAINT).text());
    }

    @Test
    public void twoAndThreePointSummary() {
        ShotMapStats s = new ShotMapStats(new CourtModel(CourtModel.Type.FIBA));
        s.add(new ShotMapStats.Spot(0, 1, true));
        s.add(new ShotMapStats.Spot(4, 3, false));
        s.add(new ShotMapStats.Spot(0, 7.5, true));
        s.add(new ShotMapStats.Spot(20, 0, true));         // off court: ignored here
        assertEquals("2PT 1/2 50%   3PT 1/1 100%", s.twoThreeText());
        assertEquals("2PT -   3PT -", new ShotMapStats(new CourtModel(CourtModel.Type.FIBA)).twoThreeText());
    }
}
