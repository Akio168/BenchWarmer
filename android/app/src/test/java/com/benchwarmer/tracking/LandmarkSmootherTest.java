package com.benchwarmer.tracking;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.PoseResult;

import org.junit.Test;

import java.util.Random;

public class LandmarkSmootherTest {
    private static final double DT = 1 / 5.0;           // pose runs about 5 times a second

    private static PoseResult pose(double x, double y, float vis) {
        PoseResult p = new PoseResult();
        for (int i = 0; i < PoseResult.NUM_LANDMARKS; i++) {
            p.x[i] = (float) x;
            p.y[i] = (float) y;
            p.visibility[i] = vis;
        }
        return p;
    }

    @Test
    public void jitterOnAStillPoseIsReducedByHalfOrMore() {
        LandmarkSmoother s = new LandmarkSmoother();
        Random rnd = new Random(1);
        double rawSq = 0, smoothSq = 0;
        int n = 0;
        for (int i = 0; i < 200; i++) {
            double noise = 0.01 * rnd.nextGaussian();
            PoseResult out = s.update(i * DT, pose(0.5 + noise, 0.5, 0.9f));
            if (i > 10) {
                rawSq += noise * noise;
                smoothSq += (out.x[11] - 0.5) * (out.x[11] - 0.5);
                n++;
            }
        }
        assertTrue("raw rms " + Math.sqrt(rawSq / n) + " smoothed rms " + Math.sqrt(smoothSq / n),
                Math.sqrt(smoothSq / n) < 0.5 * Math.sqrt(rawSq / n));
    }

    @Test
    public void aFastMovementIsFollowedWithLittleLag() {
        LandmarkSmoother s = new LandmarkSmoother();
        PoseResult out = null;
        for (int i = 0; i < 10; i++) out = s.update(i * DT, pose(0.3, 0.5, 0.9f));
        for (int i = 10; i < 16; i++) out = s.update(i * DT, pose(0.3 + 0.1 * (i - 9), 0.5, 0.9f));   // moves 0.5/s
        assertEquals("after 6 updates it should be close to the raw position", 0.9, out.x[16], 0.12);
    }

    @Test
    public void holdsTheLastSkeletonThenFadesAndFinallyGivesUp() {
        LandmarkSmoother s = new LandmarkSmoother();
        PoseResult last = null;
        for (int i = 0; i < 10; i++) last = s.update(i * DT, pose(0.4, 0.5, 0.9f));
        double t = 9 * DT;
        PoseResult held = s.update(t + 0.3, null);                    // 0.3 s without a new pose: shown unchanged
        assertNotNull(held);
        assertEquals(last.x[11], held.x[11], 1e-6);
        assertEquals(0.9, held.visibility[11], 0.05);
        PoseResult fading = s.update(t + 0.5 + 0.35, null);           // half way through the fade
        assertNotNull(fading);
        assertEquals(0.45, fading.visibility[11], 0.1);
        assertNull(s.update(t + 2.0, null));                          // too long: gone
    }

    @Test
    public void aLongGapRestartsTheFilterInsteadOfSmoothingAcrossIt() {
        LandmarkSmoother s = new LandmarkSmoother();
        for (int i = 0; i < 10; i++) s.update(i * DT, pose(0.2, 0.5, 0.9f));
        PoseResult out = s.update(9 * DT + 3.0, pose(0.8, 0.5, 0.9f));    // 3 s later the person is elsewhere
        assertEquals(0.8, out.x[0], 1e-6);
    }

    @Test
    public void nothingBeforeTheFirstPose() {
        assertNull(new LandmarkSmoother().update(0, null));
    }
}
