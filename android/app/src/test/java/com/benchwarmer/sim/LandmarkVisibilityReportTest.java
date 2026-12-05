package com.benchwarmer.sim;

import static org.junit.Assert.assertTrue;

import com.benchwarmer.shots.CourtModel;

import org.junit.Test;

import java.util.Locale;
import java.util.Random;

/** Which court landmarks are inside the picture, per camera placement? (decides what the calibration can ask for) */
public class LandmarkVisibilityReportTest {

    @Test
    public void report() {
        CourtModel c = new CourtModel(CourtModel.Type.FIBA);
        String[] names = {"key base L", "key base R", "key FT R", "key FT L", "FT line centre", "baseline centre (under rim)",
                "corner-3 on baseline L", "corner-3 on baseline R", "court corner L", "court corner R", "corner-3 meets arc L", "corner-3 meets arc R"};
        double[][] pts = {
                {-c.keyHalfWidthBaseline, c.baselineY()}, {c.keyHalfWidthBaseline, c.baselineY()},
                {c.keyHalfWidthFreeThrow, c.freeThrowY}, {-c.keyHalfWidthFreeThrow, c.freeThrowY},
                {0, c.freeThrowY}, {0, c.baselineY()},
                {-c.cornerX, c.baselineY()}, {c.cornerX, c.baselineY()},
                {-c.halfWidth, c.baselineY()}, {c.halfWidth, c.baselineY()},
                {-c.cornerX, c.cornerJoinY()}, {c.cornerX, c.cornerJoinY()}};
        int n = 300;
        StringBuilder sb = new StringBuilder("\n=== Landmarks inside the picture (% of " + n + " random cameras) ===\n");
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            sb.append(p.tag()).append('\n');
            int[] ok = new int[pts.length];
            Random rnd = new Random(100 + p.ordinal());
            for (int i = 0; i < n; i++) {
                CameraModel cam = CameraModel.random(p, rnd);
                for (int k = 0; k < pts.length; k++) {
                    double[] q = cam.project(new V3(pts[k][0], pts[k][1], Court.FLOOR));
                    if (q != null && q[0] >= 0 && q[0] <= cam.width && q[1] >= 0 && q[1] <= cam.height) ok[k]++;
                }
            }
            for (int k = 0; k < pts.length; k++) sb.append(String.format(Locale.US, "   %-28s %3d%%%n", names[k], 100 * ok[k] / n));
        }
        System.out.println(sb);
        assertTrue(true);
    }
}
