package com.benchwarmer.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

/** Checks the camera projection against the by-hand estimates in CLAUDE.md (ring and ball size from half court). */
public class CameraModelTest {

    /** Averages a value over many random cameras of one placement, normalised to a 640-pixel-wide picture. */
    private interface Measure {
        double of(CameraModel cam);
    }

    private static double average(CameraModel.Placement p, Measure m) {
        Random rnd = new Random(3);
        double sum = 0;
        int n = 200;
        for (int i = 0; i < n; i++) {
            CameraModel cam = CameraModel.random(p, rnd);
            sum += m.of(cam) * 640.0 / cam.width;
        }
        return sum / n;
    }

    @Test
    public void fromHalfCourt_ringIsAbout18to20Pixels_ballAbout10_at640() {
        double ring = average(CameraModel.Placement.CENTER, CameraModel::ringWidthPx);
        double ball = average(CameraModel.Placement.CENTER, c -> c.ballDiameterPx(c.project(new V3(0, 0, 0))[2]));
        System.out.printf("CENTER at 640 px: ring %.1f px, ball %.1f px (estimate in CLAUDE.md: 18 / 10)%n", ring, ball);
        assertTrue("ring " + ring, ring > 14 && ring < 26);
        assertTrue("ball " + ball, ball > 7 && ball < 13);
    }

    @Test
    public void fromBehindAndSideline_theRingIsBigger() {
        double center = average(CameraModel.Placement.CENTER, CameraModel::ringWidthPx);
        double behind = average(CameraModel.Placement.BEHIND, CameraModel::ringWidthPx);
        double side = average(CameraModel.Placement.SIDELINE, CameraModel::ringWidthPx);
        System.out.printf("ring width at 640 px: behind %.1f, sideline %.1f, center %.1f%n", behind, side, center);
        assertTrue(behind > center && side > center);
    }

    @Test
    public void ringIsPlacedInTheUpperPartOfThePicture() {
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            Random rnd = new Random(8);
            for (int i = 0; i < 50; i++) {
                CameraModel cam = CameraModel.random(p, rnd);
                double[] q = cam.project(new V3(0, 0, 0));
                assertTrue(p + " ring at " + q[0] + "," + q[1], q[1] > 0.05 * cam.height && q[1] < 0.40 * cam.height);
                assertTrue(q[0] > 0.30 * cam.width && q[0] < 0.70 * cam.width);
            }
        }
    }

    @Test
    public void theRimBoxHasTheNetBelowTheRing() {
        CameraModel cam = CameraModel.random(CameraModel.Placement.BEHIND, new Random(2));
        double[] box = cam.rimBox();
        double ringCentreV = cam.project(new V3(0, 0, 0))[1];
        assertTrue(box[3] > ringCentreV + 3);                        // the box reaches below the ring
        assertEquals(ringCentreV, box[1], (box[3] - box[1]));        // and the ring is inside it
    }
}
