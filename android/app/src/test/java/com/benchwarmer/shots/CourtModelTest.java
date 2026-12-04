package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class CourtModelTest {
    private final CourtModel fiba = new CourtModel(CourtModel.Type.FIBA);

    @Test
    public void fibaNumbersMatchTheRulebook() {
        assertEquals(6.75, fiba.arcRadius, 1e-9);
        assertEquals(6.60, fiba.cornerX, 1e-9);                      // 0.90 m from the sideline of a 15 m court
        assertEquals(4.225, fiba.freeThrowY, 1e-9);                  // 5.80 m from the baseline, basket centre 1.575 m from it
        assertEquals(1.415, fiba.cornerJoinY(), 0.001);              // sqrt(6.75^2 - 6.6^2)
        assertEquals(-1.575, fiba.baselineY(), 1e-9);
        double[][] k = fiba.keyCorners();
        assertEquals(-2.45, k[0][0], 1e-9);
        assertEquals(2.45, k[2][0], 1e-9);
        assertEquals(4.225, k[2][1], 1e-9);
    }

    @Test
    public void zonesAtTypicalSpots() {
        assertEquals(CourtModel.Zone.PAINT, fiba.zone(0, 1));                  // under the basket
        assertEquals(CourtModel.Zone.PAINT, fiba.zone(2.4, 4.2));              // key corner, inside
        assertEquals(CourtModel.Zone.MID_RANGE, fiba.zone(0, 5.0));            // just above the free-throw line
        assertEquals(CourtModel.Zone.MID_RANGE, fiba.zone(4, 3));              // elbow-ish
        assertEquals(CourtModel.Zone.THREE_POINT, fiba.zone(0, 7.5));          // top of the arc
        assertEquals(CourtModel.Zone.THREE_POINT, fiba.zone(5.5, 5));          // wing
        assertEquals(CourtModel.Zone.CORNER_THREE, fiba.zone(6.9, 0));         // corner
        assertEquals(CourtModel.Zone.CORNER_THREE, fiba.zone(-6.9, -1.0));
        assertEquals(CourtModel.Zone.OUTSIDE, fiba.zone(8.0, 3));              // beyond the sideline
        assertEquals(CourtModel.Zone.OUTSIDE, fiba.zone(0, -2.0));             // behind the baseline
        assertEquals(CourtModel.Zone.OUTSIDE, fiba.zone(Double.NaN, 1));
    }

    @Test
    public void boundariesOfTheArcAndTheKey() {
        assertEquals(CourtModel.Zone.MID_RANGE, fiba.zone(0, 6.74));
        assertEquals(CourtModel.Zone.THREE_POINT, fiba.zone(0, 6.76));
        assertEquals(CourtModel.Zone.MID_RANGE, fiba.zone(2.46, 2));           // just outside the key
        assertEquals(CourtModel.Zone.PAINT, fiba.zone(2.44, 2));
        assertEquals(CourtModel.Zone.PAINT, fiba.zone(0, 4.22));
        assertEquals(CourtModel.Zone.MID_RANGE, fiba.zone(0, 4.23));
        // The corner line: 6.59 is mid-range at the baseline, 6.61 is a corner three.
        assertEquals(CourtModel.Zone.MID_RANGE, fiba.zone(6.59, 0.5));
        assertEquals(CourtModel.Zone.CORNER_THREE, fiba.zone(6.61, 0.5));
        // Beyond the point where the straight line meets the arc a wide shot is a normal three, not a "corner" three.
        assertEquals(CourtModel.Zone.THREE_POINT, fiba.zone(6.7, 2.5));
    }

    @Test
    public void threePointValue() {
        assertTrue(fiba.isThreePoint(0, 7));
        assertFalse(fiba.isThreePoint(0, 5));
        assertTrue(fiba.isThreePoint(6.9, 0));
    }

    @Test
    public void oldTrapezoidKeyIsWiderAtTheBaseline() {
        CourtModel old = new CourtModel(CourtModel.Type.FIBA_OLD);
        assertEquals(CourtModel.Zone.PAINT, old.zone(2.8, -1.0));              // inside the old key near the baseline ...
        assertEquals(CourtModel.Zone.MID_RANGE, fiba.zone(2.8, -1.0));         // ... but outside the rectangular one
        assertEquals(CourtModel.Zone.MID_RANGE, old.zone(2.0, 4.0));           // narrow at the free-throw line
        assertEquals(CourtModel.Zone.PAINT, fiba.zone(2.0, 4.0));
    }

    @Test
    public void nbaArcIsFurtherOut() {
        CourtModel nba = new CourtModel(CourtModel.Type.NBA);
        assertEquals(CourtModel.Zone.MID_RANGE, nba.zone(0, 7.0));             // 7.0 m is a three in FIBA, not in the NBA
        assertEquals(CourtModel.Zone.THREE_POINT, fiba.zone(0, 7.0));
        assertEquals(CourtModel.Zone.THREE_POINT, nba.zone(0, 7.3));
    }

    @Test
    public void linesCoverTheCourt() {
        List<List<double[]>> lines = fiba.lines();
        assertTrue(lines.size() >= 5);
        int points = 0;
        for (List<double[]> l : lines) points += l.size();
        assertTrue(points > 80);
        // Every line point is on or very near the court (the arc and corner lines are inside the boundary).
        for (List<double[]> l : lines) for (double[] p : l) assertTrue(Math.abs(p[0]) <= fiba.halfWidth + 1e-9 && p[1] >= fiba.baselineY() - 1e-9);
    }

    @Test
    public void typeNamesRoundTrip() {
        for (CourtModel.Type t : CourtModel.Type.values()) assertEquals(t, CourtModel.Type.fromName(t.name()));
        assertEquals(CourtModel.Type.FIBA, CourtModel.Type.fromName("garbage"));
        assertEquals(CourtModel.Type.FIBA_OLD, CourtModel.Type.FIBA.next());
    }
}
