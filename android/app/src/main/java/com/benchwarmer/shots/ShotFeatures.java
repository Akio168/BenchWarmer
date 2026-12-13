package com.benchwarmer.shots;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.TrackPoint;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns one finished attempt into a fixed list of numbers for the make/miss model.
 *
 * Everything is measured RELATIVE TO THE RIM, so it works at any distance and camera angle:
 *  u = (ball x - rim centre x) / rim width        (0 = centred on the rim, + = to the right)
 *  v = (ball y - ring line y) / rim width         (0 = at the ring, + = BELOW it, - = above)
 *  speeds are in rim widths per second, times in seconds.
 * "ring line" is where the ring is inside the rim box (ShotConfig.rimLineFraction from the top).
 *
 * Only frames where the detector really SAW the ball ("measured") are used for positions; gaps
 * (the ball hidden in the net, out of the picture) show up as features of their own (time gaps,
 * "was the ball ever seen below the rim"). The rules' verdict and reason are inputs too, so the model
 * can learn when the rules tend to be wrong. The SAME class computes the features when training data
 * is exported and when the app runs, so they can't drift apart.
 */
public final class ShotFeatures {
    private ShotFeatures() {
    }

    /** The rules' explanation text (ShotEvent.reason) is grouped into these categories (substring match). */
    static final String[] REASONS = {
            "timeout", "came down without", "dropped through", "rolled in off", "rolled in, hidden",
            "disappeared into", "dropped out of the net", "rolled off the side", "decided after waiting"};

    public static final String[] NAMES;

    static {
        List<String> n = new ArrayList<>();
        Collections.addAll(n, "n_measured", "n_total", "duration", "rules_made");
        for (int i = 0; i < REASONS.length; i++) n.add("reason_" + i);
        Collections.addAll(n, "reason_other", "cam_behind", "cam_sideline", "cam_center", "rim_aspect", "ball_rel",
                "apex_v", "first_u", "first_v",
                "has_cross", "cross_u", "cross_vy", "cross_dt",
                "has_above", "last_above_u", "last_above_v", "last_above_vy", "last_above_gap",
                "has_below", "below_u", "below_v", "below_vy", "below_gap",
                "n_in_box", "min_abs_u_in_box", "mean_vy_in_box", "n_bounces", "min_radial", "max_gap",
                "last_u", "last_v", "last_vy", "last_meas_gap");
        NAMES = n.toArray(new String[0]);
    }

    public static final int COUNT = NAMES.length;

    /** The value of one named feature in a feature array made by {@link #compute}, or NaN if there is no array. */
    public static double value(double[] features, String name) {
        if (features == null) return Double.NaN;
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return features[i];
        throw new IllegalArgumentException("no feature named " + name);
    }

    /**
     * @param window  the ball track points of this attempt (steady coordinates), oldest first; may include predicted points
     * @param rim     the rim box in the same coordinates
     * @param rimLineFraction where the ring is inside the rim box, from its top (ShotConfig.rimLineFraction)
     * @param rules   the rules' verdict for this attempt
     * @param camera  CameraPosition.ordinal(), or -1 if unknown
     */
    public static double[] compute(List<TrackPoint> window, Detection rim, double rimLineFraction, ShotEvent rules, int camera) {
        double w = Math.max(1e-6, rim.width());
        double cx = (rim.left + rim.right) / 2.0;
        double ringY = rim.top + rimLineFraction * rim.height();
        double boxBottomV = (rim.bottom - ringY) / w;
        double boxTopV = (rim.top - ringY) / w;

        // Measured points in rim units.
        List<double[]> m = new ArrayList<>();                 // {t, u, v, vyRel}
        List<Double> sizes = new ArrayList<>();
        for (TrackPoint p : window) {
            if (!p.measured) continue;
            m.add(new double[]{p.t, (p.x - cx) / w, (p.y - ringY) / w, p.vy / w});
            sizes.add(p.size / w);
        }

        Map<String, Double> f = new LinkedHashMap<>();
        f.put("n_measured", (double) m.size());
        f.put("n_total", (double) window.size());
        f.put("duration", clamp(rules.resultTime - rules.attemptTime, 0, 10));
        f.put("rules_made", rules.made ? 1.0 : 0.0);
        boolean matched = false;
        for (int i = 0; i < REASONS.length; i++) {
            boolean hit = !matched && rules.reason.contains(REASONS[i]);
            matched |= hit;
            f.put("reason_" + i, hit ? 1.0 : 0.0);
        }
        f.put("reason_other", matched ? 0.0 : 1.0);
        for (int c = 0; c < CameraPosition.values().length; c++) {
            f.put("cam_" + CameraPosition.values()[c].tag(), camera == c ? 1.0 : 0.0);
        }
        f.put("rim_aspect", clamp(rim.height() / w, 0, 5));
        f.put("ball_rel", sizes.isEmpty() ? 0 : clamp(median(sizes), 0, 5));

        double apex = 0, resultT = rules.resultTime;
        double[] first = m.isEmpty() ? null : m.get(0);
        for (double[] p : m) apex = Math.min(apex, p[2]);
        f.put("apex_v", clamp(apex, -10, 10));
        f.put("first_u", first == null ? 0 : clamp(first[1], -10, 10));
        f.put("first_v", first == null ? 0 : clamp(first[2], -10, 10));

        // Last downward crossing of the ring line between two seen points.
        double[] cross = null;
        for (int i = 1; i < m.size(); i++) {
            double[] a = m.get(i - 1), b = m.get(i);
            if (a[2] < 0 && b[2] >= 0) {
                double fr = (0 - a[2]) / (b[2] - a[2]);
                cross = new double[]{a[1] + fr * (b[1] - a[1]), b[3], b[0] - a[0]};
            }
        }
        f.put("has_cross", cross == null ? 0.0 : 1.0);
        f.put("cross_u", cross == null ? 0 : clamp(cross[0], -10, 10));
        f.put("cross_vy", cross == null ? 0 : clamp(cross[1], -50, 50));
        f.put("cross_dt", cross == null ? 0 : clamp(cross[2], 0, 5));

        // Last point seen above the rim's bottom edge, first point seen below it.
        double[] lastAbove = null, firstBelow = null;
        for (double[] p : m) {
            if (p[2] <= boxBottomV) lastAbove = p;
            else if (firstBelow == null && lastAbove != null) firstBelow = p;
        }
        f.put("has_above", lastAbove == null ? 0.0 : 1.0);
        f.put("last_above_u", lastAbove == null ? 0 : clamp(lastAbove[1], -10, 10));
        f.put("last_above_v", lastAbove == null ? 0 : clamp(lastAbove[2], -10, 10));
        f.put("last_above_vy", lastAbove == null ? 0 : clamp(lastAbove[3], -50, 50));
        f.put("last_above_gap", lastAbove == null ? 0 : clamp(resultT - lastAbove[0], 0, 10));
        f.put("has_below", firstBelow == null ? 0.0 : 1.0);
        f.put("below_u", firstBelow == null ? 0 : clamp(firstBelow[1], -10, 10));
        f.put("below_v", firstBelow == null ? 0 : clamp(firstBelow[2], -10, 10));
        f.put("below_vy", firstBelow == null ? 0 : clamp(firstBelow[3], -50, 50));
        f.put("below_gap", firstBelow == null || lastAbove == null ? 0 : clamp(firstBelow[0] - lastAbove[0], 0, 10));

        // Inside the rim box, bounces near the rim, closest approach to the ring centre, longest gap.
        int inBox = 0;
        double minAbsU = 0, sumVy = 0;
        boolean anyInBox = false;
        for (double[] p : m) {
            if (p[2] >= boxTopV && p[2] <= boxBottomV && Math.abs(p[1]) <= 0.75) {
                inBox++;
                sumVy += p[3];
                minAbsU = anyInBox ? Math.min(minAbsU, Math.abs(p[1])) : Math.abs(p[1]);
                anyInBox = true;
            }
        }
        f.put("n_in_box", (double) inBox);
        f.put("min_abs_u_in_box", minAbsU);
        f.put("mean_vy_in_box", inBox == 0 ? 0 : clamp(sumVy / inBox, -50, 50));

        int bounces = 0;
        double[] prevNear = null;
        for (double[] p : m) {
            boolean near = Math.abs(p[1]) <= 1.2 && p[2] >= -1.0 && p[2] <= 1.5;
            if (!near) continue;
            if (prevNear != null && Math.abs(prevNear[3]) > 0.5 && Math.abs(p[3]) > 0.5
                    && Math.signum(prevNear[3]) != Math.signum(p[3])) {
                bounces++;
            }
            prevNear = p;
        }
        f.put("n_bounces", (double) bounces);

        double minRadial = 10;
        for (double[] p : m) {
            if (p[2] >= -0.6 && p[2] <= 0.9) minRadial = Math.min(minRadial, Math.hypot(p[1], p[2]));
        }
        f.put("min_radial", minRadial);

        double maxGap = 0;
        for (int i = 1; i < m.size(); i++) maxGap = Math.max(maxGap, m.get(i)[0] - m.get(i - 1)[0]);
        f.put("max_gap", clamp(maxGap, 0, 10));

        double[] last = m.isEmpty() ? null : m.get(m.size() - 1);
        f.put("last_u", last == null ? 0 : clamp(last[1], -10, 10));
        f.put("last_v", last == null ? 0 : clamp(last[2], -10, 10));
        f.put("last_vy", last == null ? 0 : clamp(last[3], -50, 50));
        f.put("last_meas_gap", last == null ? 10 : clamp(resultT - last[0], 0, 10));

        double[] out = new double[COUNT];
        for (int i = 0; i < COUNT; i++) {
            Double v = f.get(NAMES[i]);
            if (v == null) throw new IllegalStateException("feature not computed: " + NAMES[i]);
            out[i] = v;
        }
        return out;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double median(List<Double> v) {
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        return s.get(s.size() / 2);
    }
}
