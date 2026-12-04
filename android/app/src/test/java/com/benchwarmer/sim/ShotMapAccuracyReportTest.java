package com.benchwarmer.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.shots.CourtCalibration;
import com.benchwarmer.shots.CourtModel;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * How accurate would the shot map be? For random cameras at each placement: tap the four key corners with a
 * finger-sized error, build the calibration, and locate shooters standing at known spots on the court (their feet
 * with a little box noise). Reports, per placement and tap error: how often all four key corners are inside the picture,
 * how often the calibration is refused, the median and 90th-percentile position error in metres, and how often
 * the shot lands in the right ZONE. Tap error is in pixels of a 640-wide picture (scaled for 1280).
 * Run bigger with -Dsim.sessions=500 (the number of cameras per placement).
 */
public class ShotMapAccuracyReportTest {

    private static double[][] keyPixels(CameraModel cam, CourtModel court) {
        double[][] corners = court.keyCorners(), px = new double[4][];
        for (int i = 0; i < 4; i++) {
            double[] q = cam.project(new V3(corners[i][0], corners[i][1], Court.FLOOR));
            if (q == null) return null;
            px[i] = new double[]{q[0], q[1]};
        }
        return px;
    }

    private static boolean insideFrame(CameraModel cam, double[] p) {
        return p[0] >= 0 && p[0] <= cam.width && p[1] >= 0 && p[1] <= cam.height;
    }

    private static double percentile(List<Double> sorted, double q) {
        if (sorted.isEmpty()) return Double.NaN;
        return sorted.get(Math.min(sorted.size() - 1, (int) (q * sorted.size())));
    }

    @Test
    public void zeroNoiseGivesAnExactMap_forBothTapOrders() {
        // The geometry check: perfect taps and perfect feet must give (almost) zero error, with either baseline corner first.
        CourtModel court = new CourtModel(CourtModel.Type.FIBA);
        Random rnd = new Random(5);
        int checked = 0;
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            for (int c = 0; c < 60; c++) {
                CameraModel cam = CameraModel.random(p, rnd);
                double[][] px = keyPixels(cam, court);
                if (px == null || !insideFrame(cam, px[0]) || !insideFrame(cam, px[1]) || !insideFrame(cam, px[2]) || !insideFrame(cam, px[3])) continue;
                double[][] taps = rnd.nextBoolean() ? px : new double[][]{px[1], px[0], px[3], px[2]};     // start at either baseline corner
                CourtCalibration cal = CourtCalibration.create(CourtModel.Type.FIBA, cam.width, cam.height, taps);
                for (int k = 0; k < 10; k++) {
                    double x = -5 + 10 * rnd.nextDouble(), y = -1 + 9 * rnd.nextDouble();
                    double[] q = cam.project(new V3(x, y, Court.FLOOR));
                    if (q == null) continue;                                         // behind the camera
                    double[] est = cal.toCourt(q[0], q[1]);
                    assertEquals(p + " x", x, est[0], 1e-4);
                    assertEquals(p + " y", y, est[1], 1e-4);
                    checked++;
                }
            }
        }
        assertTrue("checked " + checked, checked > 200);
    }

    @Test
    public void accuracyWithFingerSizedTapErrors() {
        int cameras = Integer.getInteger("sim.sessions", 120);
        CourtModel court = new CourtModel(CourtModel.Type.FIBA);
        double[] tapNoise = {0, 3, 6, 10};
        StringBuilder out = new StringBuilder(String.format(Locale.US,
                "%n=== Shot map accuracy (%d random cameras per placement; tap error in px of a 640-wide picture) ===%n", cameras));
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            int visible = 0;
            List<CameraModel> usable = new ArrayList<>();
            Random rnd = new Random(100 + p.ordinal());
            for (int c = 0; c < cameras; c++) {
                CameraModel cam = CameraModel.random(p, rnd);
                double[][] px = keyPixels(cam, court);
                if (px != null && insideFrame(cam, px[0]) && insideFrame(cam, px[1]) && insideFrame(cam, px[2]) && insideFrame(cam, px[3])) {
                    visible++;
                    usable.add(cam);
                }
            }
            out.append(String.format(Locale.US, "%-9s all four key corners inside the picture: %d of %d cameras (%.0f%%)%n",
                    p.tag(), visible, cameras, 100.0 * visible / cameras));
            for (double sigma : tapNoise) {
                List<Double> errors = new ArrayList<>();
                int refused = 0, zoneOk = 0, located = 0;
                Random r2 = new Random(7 + p.ordinal());
                for (CameraModel cam : usable) {
                    double[][] px = keyPixels(cam, court);
                    double s = sigma * cam.width / 640.0;
                    double[][] taps = new double[4][];
                    for (int i = 0; i < 4; i++) taps[i] = new double[]{px[i][0] + s * r2.nextGaussian(), px[i][1] + s * r2.nextGaussian()};
                    if (r2.nextBoolean()) taps = new double[][]{taps[1], taps[0], taps[3], taps[2]};
                    CourtCalibration cal;
                    try {
                        cal = CourtCalibration.create(CourtModel.Type.FIBA, cam.width, cam.height, taps);
                    } catch (IllegalArgumentException e) {
                        refused++;
                        continue;
                    }
                    for (int k = 0; k < 30; k++) {
                        ShotSampler.Shot shot = ShotSampler.sample(r2, 1.0);
                        double[] q = cam.project(new V3(shot.shooter.x, shot.shooter.y, Court.FLOOR));
                        if (q == null || q[0] < 5 || q[0] > cam.width - 5 || q[1] < 5 || q[1] > cam.height - 5) continue;   // feet not in the picture
                        double h = cam.focalPx * 1.85 / q[2];                                       // person height in pixels
                        double u = q[0] + 0.03 * h * r2.nextGaussian(), v = q[1] + 0.02 * h * r2.nextGaussian();   // box noise
                        double[] est = cal.toCourt(u, v);
                        if (Double.isNaN(est[0])) continue;
                        located++;
                        errors.add(Math.hypot(est[0] - shot.shooter.x, est[1] - shot.shooter.y));
                        if (court.zone(est[0], est[1]) == court.zone(shot.shooter.x, shot.shooter.y)) zoneOk++;
                    }
                }
                Collections.sort(errors);
                out.append(String.format(Locale.US,
                        "          tap error %2.0f px: refused %2d | median error %5.2f m | 90th percentile %5.2f m | right zone %5.1f%% (%d spots)%n",
                        sigma, refused, percentile(errors, 0.5), percentile(errors, 0.9), 100.0 * zoneOk / Math.max(1, located), located));
            }
        }
        System.out.println(out);
        assertTrue(true);
    }
}
