package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.TrackPoint;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ShotFeaturesTest {

    /** Rim box x 400-460 (width 60, centre 430), y 200-215 (height 15): ring line at y = 203.75. */
    private static final Detection RIM = new Detection(1, "rim", 0.9f, 400, 200, 460, 215);

    private static double f(double[] x, String name) {
        int i = Arrays.asList(ShotFeatures.NAMES).indexOf(name);
        assertTrue("unknown feature " + name, i >= 0);
        return x[i];
    }

    private static TrackPoint pt(double t, double x, double y, double vy, boolean measured) {
        return new TrackPoint(t, x, y, 0, vy, 14, measured, 5);
    }

    @Test
    public void namesAreUniqueAndAllComputed() {
        assertEquals(ShotFeatures.COUNT, new java.util.HashSet<>(Arrays.asList(ShotFeatures.NAMES)).size());
        double[] x = ShotFeatures.compute(new ArrayList<>(), RIM, 0.25, new ShotEvent(false, 1, 2, "timeout"), -1);
        assertEquals(ShotFeatures.COUNT, x.length);
        assertEquals(0, f(x, "n_measured"), 0);
        assertEquals(1, f(x, "reason_0"), 0);           // "timeout"
        assertEquals(0, f(x, "rules_made"), 0);
    }

    @Test
    public void aCleanMake_crossesTheRingInTheMiddle_andIsSeenBelow() {
        List<TrackPoint> w = Arrays.asList(
                pt(1.00, 430, 120, 300, true), pt(1.07, 431, 160, 500, true), pt(1.13, 431, 200, 700, true),
                pt(1.20, 432, 245, 900, true));          // crosses the ring line (y 203.75) between the 3rd and 4th point
        double[] x = ShotFeatures.compute(w, RIM, 0.25, new ShotEvent(true, 1.0, 1.20, "dropped through the rim"), 0);
        assertEquals(1, f(x, "has_cross"), 0);
        assertTrue(Math.abs(f(x, "cross_u")) < 0.1);
        assertEquals(1, f(x, "has_below"), 0);
        assertEquals(1, f(x, "cam_behind"), 0);
        assertEquals(1, f(x, "rules_made"), 0);
        assertEquals(1, f(x, "reason_2"), 0);            // "dropped through"
        assertTrue(f(x, "apex_v") < -1);                  // it was well above the ring (in rim widths)
    }

    @Test
    public void aBallNeverSeenBelow_hasNoBelowFeatures_andALongGap() {
        List<TrackPoint> w = Arrays.asList(
                pt(1.00, 430, 120, 300, true), pt(1.07, 430, 160, 500, true), pt(1.13, 430, 200, 600, false),
                pt(1.20, 430, 240, 700, false));
        double[] x = ShotFeatures.compute(w, RIM, 0.25, new ShotEvent(true, 1.0, 1.60, "disappeared into the net"), 1);
        assertEquals(0, f(x, "has_below"), 0);
        assertEquals(2, f(x, "n_measured"), 0);
        assertEquals(4, f(x, "n_total"), 0);
        assertEquals(0.53, f(x, "last_meas_gap"), 0.01);   // last seen at t = 1.07, decided at 1.60
        assertEquals(1, f(x, "cam_sideline"), 0);
    }

    @Test
    public void sizeDoesNotMatter_everythingIsRelativeToTheRim() {
        // The same shot drawn at twice the size gives the same features.
        List<TrackPoint> small = Arrays.asList(pt(1.0, 430, 150, 400, true), pt(1.1, 431, 250, 800, true));
        Detection big = new Detection(1, "rim", 0.9f, 800, 400, 920, 430);       // rim box 2x wider, 2x taller, moved
        List<TrackPoint> large = Arrays.asList(
                new TrackPoint(1.0, 860, 300, 0, 800, 28, true, 5), new TrackPoint(1.1, 862, 500, 0, 1600, 28, true, 5));
        ShotEvent e = new ShotEvent(true, 1.0, 1.1, "dropped through the rim");
        double[] a = ShotFeatures.compute(small, RIM, 0.25, e, 0);
        double[] b = ShotFeatures.compute(large, big, 0.25, e, 0);
        for (String n : new String[]{"cross_u", "apex_v", "first_v", "last_v", "last_vy"}) {
            assertEquals(n, f(a, n), f(b, n), 0.05);
        }
    }
}
