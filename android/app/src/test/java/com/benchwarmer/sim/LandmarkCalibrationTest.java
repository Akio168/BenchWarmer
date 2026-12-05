package com.benchwarmer.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.benchwarmer.shots.CourtCalibration;
import com.benchwarmer.shots.CourtModel;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/** Calibration from any visible landmarks (not only the four key corners): exactness, refusals, and the gain in the simulation. */
public class LandmarkCalibrationTest {

    private static final CourtModel.Type TYPE = CourtModel.Type.FIBA;

    /** Landmarks whose picture point is inside the frame (a margin keeps a finger able to reach them): ids and picture points. */
    private static Object[] visible(CameraModel cam, CourtModel court, double margin) {
        double[][] lm = court.landmarks();
        List<Integer> ids = new ArrayList<>();
        List<double[]> px = new ArrayList<>();
        for (int k = 0; k < lm.length; k++) {
            double[] q = cam.project(new V3(lm[k][0], lm[k][1], Court.FLOOR));
            if (q != null && q[0] >= margin && q[0] <= cam.width - margin && q[1] >= margin && q[1] <= cam.height - margin) {
                ids.add(k);
                px.add(new double[]{q[0], q[1]});
            }
        }
        int[] idArr = new int[ids.size()];
        for (int i = 0; i < idArr.length; i++) idArr[i] = ids.get(i);
        return new Object[]{idArr, px.toArray(new double[0][])};
    }

    private static boolean buildable(int[] ids, double[][] px, CameraModel cam) {
        if (ids.length < 4) return false;
        try {
            CourtCalibration.createFromLandmarks(TYPE, cam.width, cam.height, ids, px);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Test
    public void perfectTapsGiveAnExactMap_withAnyVisibleLandmarks() {
        CourtModel court = new CourtModel(TYPE);
        Random rnd = new Random(11);
        int checked = 0;
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            for (int c = 0; c < 80; c++) {
                CameraModel cam = CameraModel.random(p, rnd);
                Object[] v = visible(cam, court, 0);
                int[] ids = (int[]) v[0];
                double[][] px = (double[][]) v[1];
                if (!buildable(ids, px, cam)) continue;
                CourtCalibration cal = CourtCalibration.createFromLandmarks(TYPE, cam.width, cam.height, ids, px);
                for (int k = 0; k < 10; k++) {
                    double x = -5 + 10 * rnd.nextDouble(), y = -1 + 9 * rnd.nextDouble();
                    double[] q = cam.project(new V3(x, y, Court.FLOOR));
                    if (q == null) continue;
                    double[] est = cal.toCourt(q[0], q[1]);
                    assertEquals(p + " x", x, est[0], 1e-3);
                    assertEquals(p + " y", y, est[1], 1e-3);
                    checked++;
                }
            }
        }
        assertTrue("checked " + checked, checked > 300);
    }

    @Test
    public void textRoundTripKeepsTheLandmarks() {
        CourtModel court = new CourtModel(TYPE);
        Random rnd = new Random(3);
        for (int c = 0; c < 50; c++) {
            CameraModel cam = CameraModel.random(CameraModel.Placement.CENTER, rnd);
            Object[] v = visible(cam, court, 0);
            int[] ids = (int[]) v[0];
            double[][] px = (double[][]) v[1];
            if (!buildable(ids, px, cam)) continue;
            CourtCalibration a = CourtCalibration.createFromLandmarks(TYPE, cam.width, cam.height, ids, px);
            CourtCalibration b = CourtCalibration.fromText(a.toText());
            assertNotNull(b);
            double[] pa = a.toCourt(cam.width / 2.0, cam.height * 0.8), pb = b.toCourt(cam.width / 2.0, cam.height * 0.8);
            assertEquals(pa[0], pb[0], 0.01);
            assertEquals(pa[1], pb[1], 0.01);
            return;
        }
        fail("no usable camera");
    }

    @Test
    public void landmarksOnOneLineAreRefused() {
        // key corners on the baseline + baseline middle + court corner: all on the baseline
        double[][] px = {{100, 100}, {200, 100}, {300, 100}, {400, 100}};
        try {
            CourtCalibration.createFromLandmarks(TYPE, 640, 480, new int[]{0, 1, 5, 8}, px);
            fail("expected refusal");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("line"));
        }
    }

    @Test
    public void swappedLeftRightStillWorks() {
        // The user taps every landmark with left and right swapped: the fit notices the mirror image and mirrors the labels.
        CourtModel court = new CourtModel(TYPE);
        Random rnd = new Random(9);
        for (int c = 0; c < 80; c++) {
            CameraModel cam = CameraModel.random(CameraModel.Placement.BEHIND, rnd);
            Object[] v = visible(cam, court, 0);
            int[] ids = (int[]) v[0];
            double[][] px = (double[][]) v[1];
            if (!buildable(ids, px, cam)) continue;
            int[] swapped = ids.clone();
            for (int i = 0; i < swapped.length; i++) if (swapped[i] != 4 && swapped[i] != 5) swapped[i] ^= 1;   // pairs (0,1) (2,3) (6,7) (8,9)
            if (!buildable(swapped, px, cam)) continue;
            CourtCalibration good = CourtCalibration.createFromLandmarks(TYPE, cam.width, cam.height, ids, px);
            CourtCalibration other = CourtCalibration.createFromLandmarks(TYPE, cam.width, cam.height, swapped, px);
            double[] a = good.toCourt(cam.width / 2.0, cam.height * 0.7), b = other.toCourt(cam.width / 2.0, cam.height * 0.7);
            assertEquals(a[0], b[0], 1e-3);
            assertEquals(a[1], b[1], 1e-3);
            return;
        }
        fail("no usable camera");
    }

    @Test
    public void report_coverageAndAccuracy_classicFourCornersVersusAnyVisibleLandmarks() {
        int cameras = Integer.getInteger("sim.sessions", 150);
        CourtModel court = new CourtModel(TYPE);
        StringBuilder out = new StringBuilder(String.format(Locale.US, "%n=== Calibration coverage and accuracy, %d random cameras per placement ===%n", cameras));
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            Random rnd = new Random(500 + p.ordinal());
            int classic = 0, anyLandmarks = 0;
            List<CameraModel> usable = new ArrayList<>();
            for (int c = 0; c < cameras; c++) {
                CameraModel cam = CameraModel.random(p, rnd);
                Object[] k = visible(cam, court, 0);
                int[] ids = (int[]) k[0];
                boolean key = contains(ids, 0) && contains(ids, 1) && contains(ids, 2) && contains(ids, 3);
                if (key) classic++;
                Object[] v = visible(cam, court, 12);                         // a finger must reach it: 12 px away from the edge
                if (buildable((int[]) v[0], (double[][]) v[1], cam)) {
                    anyLandmarks++;
                    usable.add(cam);
                }
            }
            out.append(String.format(Locale.US, "%-9s all 4 key corners in the picture %3.0f%% | enough landmarks for a calibration %3.0f%%%n",
                    p.tag(), 100.0 * classic / cameras, 100.0 * anyLandmarks / cameras));
            for (double sigma : new double[]{3, 6}) {
                List<Double> errors = new ArrayList<>();
                int zoneOk = 0, located = 0, refused = 0;
                Random r2 = new Random(21 + p.ordinal());
                for (CameraModel cam : usable) {
                    Object[] v = visible(cam, court, 12);
                    int[] ids = (int[]) v[0];
                    double[][] px = (double[][]) v[1];
                    double s = sigma * cam.width / 640.0;
                    double[][] taps = new double[px.length][];
                    for (int i = 0; i < px.length; i++) taps[i] = new double[]{px[i][0] + s * r2.nextGaussian(), px[i][1] + s * r2.nextGaussian()};
                    CourtCalibration cal;
                    try {
                        cal = CourtCalibration.createFromLandmarks(TYPE, cam.width, cam.height, ids, taps);
                    } catch (IllegalArgumentException e) {
                        refused++;
                        if (refused == 1) out.append("          (first refusal: ").append(e.getMessage()).append(")").append(System.lineSeparator());
                        continue;
                    }
                    for (int k = 0; k < 30; k++) {
                        ShotSampler.Shot shot = ShotSampler.sample(r2, 1.0);
                        double[] q = cam.project(new V3(shot.shooter.x, shot.shooter.y, Court.FLOOR));
                        if (q == null || q[0] < 5 || q[0] > cam.width - 5 || q[1] < 5 || q[1] > cam.height - 5) continue;
                        double h = cam.focalPx * 1.85 / q[2];
                        double[] est = cal.toCourt(q[0] + 0.03 * h * r2.nextGaussian(), q[1] + 0.02 * h * r2.nextGaussian());
                        if (Double.isNaN(est[0])) continue;
                        located++;
                        errors.add(Math.hypot(est[0] - shot.shooter.x, est[1] - shot.shooter.y));
                        if (court.zone(est[0], est[1]) == court.zone(shot.shooter.x, shot.shooter.y)) zoneOk++;
                    }
                }
                Collections.sort(errors);
                out.append(String.format(Locale.US, "          tap error %2.0f px (all visible landmarks, least squares): refused %d | median %5.2f m | 90th %5.2f m | right zone %5.1f%%%n",
                        sigma, refused, errors.isEmpty() ? Double.NaN : errors.get(errors.size() / 2),
                        errors.isEmpty() ? Double.NaN : errors.get((int) (0.9 * errors.size())), 100.0 * zoneOk / Math.max(1, located)));
            }
        }
        System.out.println(out);
        assertNull(null);
    }

    private static boolean contains(int[] a, int v) {
        for (int x : a) if (x == v) return true;
        return false;
    }
}
