package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class ShotAreasTest {

    private final CourtModel court = new CourtModel(CourtModel.Type.FIBA_OLD);

    private static List<ShotMapStats.Spot> shots(double x, double y, int made, int missed) {
        List<ShotMapStats.Spot> out = new ArrayList<>();
        for (int i = 0; i < made + missed; i++) out.add(new ShotMapStats.Spot(x, y, i < made));
        return out;
    }

    @Test
    public void namesEachPartOfTheCourt() {
        assertEquals(ShotAreas.Area.PAINT, ShotAreas.of(court, 0, 2));
        assertEquals(ShotAreas.Area.RIGHT_MID, ShotAreas.of(court, 4.5, 2));
        assertEquals(ShotAreas.Area.LEFT_MID, ShotAreas.of(court, -4.5, 2));
        assertEquals(ShotAreas.Area.MIDDLE_MID, ShotAreas.of(court, 0, 5.5));
        assertEquals(ShotAreas.Area.TOP_THREE, ShotAreas.of(court, 0, 7.5));
        assertEquals(ShotAreas.Area.RIGHT_THREE, ShotAreas.of(court, 5.5, 6));
        assertEquals(ShotAreas.Area.LEFT_THREE, ShotAreas.of(court, -6.9, 0));
        // behind the basket stays on its own side
        assertEquals(ShotAreas.Area.LEFT_MID, ShotAreas.of(court, -4.5, -1));
        assertEquals(ShotAreas.Area.RIGHT_MID, ShotAreas.of(court, 4.5, -1));
    }

    @Test
    public void namesABestAreaOnlyFromEnoughShots() {
        ShotAreas.Tally t = new ShotAreas.Tally();
        t.add(court, shots(0, 2, 3, 0));                     // 3 of 3: too few to count
        assertNull(t.best());
        t.add(court, shots(4.5, 2, 5, 3));
        assertNull(t.best());                                // nothing to beat yet
        assertEquals(ShotAreas.Area.RIGHT_MID, t.busiest());
        t.add(court, shots(0, 5.5, 7, 2));
        assertEquals(ShotAreas.Area.MIDDLE_MID, t.best());
        assertEquals(ShotAreas.Area.RIGHT_MID, t.mostMisses());
        assertEquals(20, t.totalShots());
        assertEquals(15, t.totalMakes());
    }

    @Test
    public void leavesOutPositionsOutsideTheCourt() {
        ShotAreas.Tally t = new ShotAreas.Tally();
        t.add(court, shots(11.3, 10.3, 1, 0));
        assertEquals(0, t.totalShots());
    }

    @Test
    public void spreadingSeparatesMarksButNeverFar() {
        double[][] same = {{1, 1}, {1, 1}, {1, 1}};
        double[][] out = ShotAreas.spread(same, 0.3, 0.4);
        for (int i = 0; i < out.length; i++) {
            assertTrue(Math.hypot(out[i][0] - 1, out[i][1] - 1) <= 0.4 + 1e-9);
            for (int j = i + 1; j < out.length; j++) assertTrue(Math.hypot(out[i][0] - out[j][0], out[i][1] - out[j][1]) > 0.2);
        }
        assertEquals(1, same[0][0], 0);                      // the input is left alone
        double[][] apart = ShotAreas.spread(new double[][]{{0, 0}, {3, 0}}, 0.3, 0.4);
        assertEquals(3, apart[1][0], 1e-9);
    }
}
