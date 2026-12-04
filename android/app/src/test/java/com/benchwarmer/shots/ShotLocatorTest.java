package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class ShotLocatorTest {

    private static List<ShotLocator.TimedBox> standing(double from, double to, double cx, double bottom) {
        List<ShotLocator.TimedBox> l = new ArrayList<>();
        for (double t = from; t <= to; t += 0.07) l.add(new ShotLocator.TimedBox(t, cx - 20, bottom - 120, cx + 20, bottom));
        return l;
    }

    @Test
    public void feetAreTheMedianBeforeTheJump_notTheAirborneFeetAtTheRelease() {
        List<ShotLocator.TimedBox> boxes = standing(8.0, 9.7, 300, 400);            // standing on the floor until t = 9.7
        // The jump: the feet rise 40 px in the last 0.3 s before the release at t = 10.0.
        for (double t = 9.78; t <= 10.0; t += 0.07) boxes.add(new ShotLocator.TimedBox(t, 280, 240, 320, 360));
        double[] f = ShotLocator.feet(boxes, 10.0, 640, 480);
        assertNotNull(f);
        assertEquals(300, f[0], 1);
        assertEquals(400, f[1], 1);                                                 // floor level, not 360
    }

    @Test
    public void aFewBadBoxesDoNotMatter() {
        List<ShotLocator.TimedBox> boxes = standing(9.1, 9.7, 300, 400);
        boxes.add(new ShotLocator.TimedBox(9.4, 100, 50, 140, 150));               // a wrong detection far away
        double[] f = ShotLocator.feet(boxes, 10.0, 640, 480);
        assertEquals(300, f[0], 1);
        assertEquals(400, f[1], 1);
    }

    @Test
    public void boxesCutOffByTheFrameEdgeAreIgnored() {
        List<ShotLocator.TimedBox> boxes = new ArrayList<>();
        for (double t = 9.1; t <= 9.7; t += 0.07) boxes.add(new ShotLocator.TimedBox(t, 300, 300, 340, 480));   // feet at the bottom edge: cut
        assertNull(ShotLocator.feet(boxes, 10.0, 640, 480));
    }

    @Test
    public void fallsBackToAWiderWindow_andNeedsAtLeastTwoBoxes() {
        List<ShotLocator.TimedBox> late = standing(9.6, 9.9, 300, 400);              // only boxes in the last 0.4 s: the narrow window has none
        assertNotNull(ShotLocator.feet(late, 10.0, 640, 480));
        List<ShotLocator.TimedBox> one = new ArrayList<>();
        one.add(new ShotLocator.TimedBox(9.5, 280, 280, 320, 400));
        assertNull(ShotLocator.feet(one, 10.0, 640, 480));
        assertNull(ShotLocator.feet(new ArrayList<ShotLocator.TimedBox>(), 10.0, 640, 480));
    }

    @Test
    public void locateUsesTheCalibrationAndTheCameraOffset() {
        // A picture quad for the key; the feet of the shooter in the middle of the key.
        double[][] taps = {{200, 400}, {440, 410}, {420, 250}, {230, 245}};
        CourtCalibration cal = CourtCalibration.create(CourtModel.Type.FIBA, 640, 480, taps);
        double[] mid = cal.toImage(0, 1.5);                                         // a point inside the key, picture pixels
        List<ShotLocator.TimedBox> boxes = standing(9.1, 9.7, mid[0], mid[1]);
        double[] spot = ShotLocator.locate(boxes, 10.0, 640, 480, cal, 0, 0);
        assertNotNull(spot);
        assertEquals(0, spot[0], 0.05);
        assertEquals(1.5, spot[1], 0.05);
        // The camera moved 10 px right: the same boxes shifted by +10 and the offset removed give the same spot.
        List<ShotLocator.TimedBox> shifted = new ArrayList<>();
        for (ShotLocator.TimedBox b : boxes) shifted.add(new ShotLocator.TimedBox(b.t, b.left + 10, b.top, b.right + 10, b.bottom));
        double[] again = ShotLocator.locate(shifted, 10.0, 640, 480, cal, 10, 0);
        assertEquals(0, again[0], 0.05);
    }

    @Test
    public void aResultFarOffTheCourtIsRejected() {
        double[][] taps = {{200, 400}, {440, 410}, {420, 250}, {230, 245}};
        CourtCalibration cal = CourtCalibration.create(CourtModel.Type.FIBA, 640, 480, taps);
        List<ShotLocator.TimedBox> boxes = standing(9.1, 9.7, 320, 252);             // feet almost at the horizon line of the quad: absurd distance
        double[] r = ShotLocator.locate(boxes, 10.0, 640, 480, cal, 0, 0);
        assertTrue(r == null || (Math.abs(r[0]) <= 14 && r[1] <= 22));
    }
}
