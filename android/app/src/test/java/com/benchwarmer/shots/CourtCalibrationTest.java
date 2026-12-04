package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

public class CourtCalibrationTest {
    /** A plausible picture of the key from a camera on the court: far side (free-throw line) is higher up and narrower. */
    private static final double[][] PICTURE = {{180, 400}, {460, 420}, {430, 250}, {240, 245}};   // baseline-ish pair first (bottom), then up

    @Test
    public void tappedCornersLandOnTheKeyCorners_inBothTapOrders() {
        CourtCalibration a = CourtCalibration.create(CourtModel.Type.FIBA, 640, 480, PICTURE);
        // The same four points tapped starting from the OTHER baseline corner (T1=right, T2=left, T3=FT-left, T4=FT-right).
        double[][] other = {PICTURE[1], PICTURE[0], PICTURE[3], PICTURE[2]};
        CourtCalibration b = CourtCalibration.create(CourtModel.Type.FIBA, 640, 480, other);
        double[] pa = a.toCourt(PICTURE[0][0], PICTURE[0][1]);
        double[] pb = b.toCourt(PICTURE[0][0], PICTURE[0][1]);
        assertEquals(pa[0], pb[0], 1e-6);                                        // the two orders give the SAME court (no mirror)
        assertEquals(pa[1], pb[1], 1e-6);
        assertEquals(-1.575, pa[1], 1e-6);                                        // on the baseline
        assertEquals(2.45, Math.abs(pa[0]), 1e-6);                                // at a corner of the key
    }

    @Test
    public void roundTripPictureCourtPicture() {
        CourtCalibration c = CourtCalibration.create(CourtModel.Type.FIBA, 640, 480, PICTURE);
        double[] court = c.toCourt(320, 330);
        double[] back = c.toImage(court[0], court[1]);
        assertEquals(320, back[0], 1e-6);
        assertEquals(330, back[1], 1e-6);
    }

    @Test
    public void crossedTapsAreRejectedWithAHelpfulMessage() {
        double[][] bowTie = {{180, 400}, {430, 250}, {460, 420}, {240, 245}};
        try {
            CourtCalibration.create(CourtModel.Type.FIBA, 640, 480, bowTie);
            fail("should have been rejected");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("cross"));
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void tapsOutsideThePictureAreRejected() {
        CourtCalibration.create(CourtModel.Type.FIBA, 640, 480, new double[][]{{-300, 400}, {460, 420}, {430, 250}, {240, 245}});
    }

    @Test
    public void linesInTheImageStartAtTheKeyCorners() {
        CourtCalibration c = CourtCalibration.create(CourtModel.Type.FIBA, 640, 480, PICTURE);
        assertTrue(c.linesInImage().size() >= 5);
        // The key line (second polyline) begins at the baseline-left corner: one of the tapped baseline points.
        double[] first = c.linesInImage().get(1).get(0);
        boolean matchesATap = false;
        for (double[] t : PICTURE) if (Math.hypot(t[0] - first[0], t[1] - first[1]) < 1e-3) matchesATap = true;
        assertTrue(matchesATap);
    }

    @Test
    public void textRoundTrip_andBadTextGivesNull() {
        CourtCalibration c = CourtCalibration.create(CourtModel.Type.NBA, 1280, 960, new double[][]{{360, 800}, {920, 840}, {860, 500}, {480, 490}});
        CourtCalibration d = CourtCalibration.fromText(c.toText());
        assertNotNull(d);
        assertEquals(CourtModel.Type.NBA, d.court.type);
        assertEquals(1280, d.frameWidth);
        double[] a = c.toCourt(700, 600), b = d.toCourt(700, 600);
        assertEquals(a[0], b[0], 1e-3);
        assertEquals(a[1], b[1], 1e-3);
        assertNull(CourtCalibration.fromText(""));
        assertNull(CourtCalibration.fromText("garbage"));
        assertNull(CourtCalibration.fromText(null));
    }
}
