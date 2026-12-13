package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.BallTracker;
import com.benchwarmer.tracking.TrackPoint;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Diagnostic for the "depth hint" idea (2026-12-14): does the apparent size of the ball, relative to the rim width, tell us whether the ball
 * passed IN the rim plane (a real make) or in front of / behind it (a bounce-out, a front-rim miss)? Replays every registered labelled session
 * with the shipped defaults (and, in lockstep, with the rules alone) and writes ml/data/depth_diag.csv, one row per matched real or
 * non-shot attempt. Sizes are TrackPoint.size (the tracker's smoothed box diameter) divided by the rim box width. Report only.
 */
public class DepthDiagTest {

    private static double median(List<Double> v) {
        if (v.isEmpty()) return Double.NaN;
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        return s.get(s.size() / 2);
    }

    @Test
    public void report() throws IOException {
        List<SessionRegistry.Entry> sets = SessionRegistry.load(null);
        assumeTrue("session files / labels missing", !sets.isEmpty());
        new File("../../ml/data").mkdirs();
        try (PrintWriter w = new PrintWriter(new File("../../ml/data/depth_diag.csv"))) {
            w.println("session,view,idx,truth,app_made,rules_made,reason,n_meas,min_radial,n_bounces,min_abs_u,"
                    + "s_all,s_above,s_ring,s_below,s_late,s_early,s_apex,n_above,n_ring,n_below,n_late,n_early,rim_w");
            for (SessionRegistry.Entry s : sets) {
                List<SessionRegistry.Label> labels = s.freshLabels();
                ShotConfig cfg = new ShotConfig();
                ShotConfig rulesCfg = new ShotConfig();
                rulesCfg.modelDecidesOffCentre = false;
                rulesCfg.rimRattleBounces = 0;
                ShotSession session = new ShotSession(cfg, new BallTracker.Config());
                ShotSession rulesSession = new ShotSession(rulesCfg, new BallTracker.Config());
                String width = ReplayTest.headerValue(s.csv, "width");
                for (ShotSession x : new ShotSession[]{session, rulesSession}) {
                    if (width != null) x.setFrameWidth(Integer.parseInt(width));
                    x.setCameraPosition(s.cameraPosition());
                }
                List<Double[]> rulesEvents = new ArrayList<>();       // {attemptTime, made}
                int k = 0;
                for (ReplayTest.Frame f : ReplayTest.allProcessedFrames(s.csv, ReplayTest.readDetections(s.csv))) {
                    List<Detection> all = new ArrayList<>(f.balls);
                    all.addAll(f.rims);
                    ShotEvent re = rulesSession.update(f.t, all, f.moving);
                    if (re != null) rulesEvents.add(new Double[]{re.attemptTime, re.made ? 1.0 : 0.0});
                    ShotEvent e = session.update(f.t, all, f.moving);
                    if (e == null) continue;
                    k++;
                    SessionRegistry.Label best = null;
                    double bestD = 0.6;
                    for (SessionRegistry.Label l : labels) {
                        double d = Math.abs(l.key - e.attemptTime);
                        if (!l.used && d < bestD) {
                            bestD = d;
                            best = l;
                        }
                    }
                    Detection rim = session.lastRim();
                    if (best == null || rim == null || !best.real()) continue;
                    best.used = true;
                    double rulesMade = e.made ? 1 : 0;
                    for (Double[] r : rulesEvents) if (Math.abs(r[0] - e.attemptTime) < 0.05) rulesMade = r[1];
                    double rw = Math.max(1e-6, rim.width());
                    double ringY = rim.top + cfg.rimLineFraction * rim.height();
                    double cx = (rim.left + rim.right) / 2.0;
                    double boxBottomV = (rim.bottom - ringY) / rw;
                    List<TrackPoint> m = new ArrayList<>();
                    for (TrackPoint p : session.lastWindow()) if (p.measured) m.add(p);
                    // time of the last downward crossing of the ring line, else the result time
                    double tCross = Double.NaN;
                    for (int i = 1; i < m.size(); i++) {
                        double va = (m.get(i - 1).y - ringY) / rw, vb = (m.get(i).y - ringY) / rw;
                        if (va < 0 && vb >= 0) tCross = m.get(i).t;
                    }
                    if (Double.isNaN(tCross)) tCross = e.resultTime;
                    List<Double> all_ = new ArrayList<>(), above = new ArrayList<>(), ring = new ArrayList<>(), below = new ArrayList<>(),
                            late = new ArrayList<>(), early = new ArrayList<>();
                    double apexV = 0, apexS = Double.NaN, minAbsU = 9;
                    for (TrackPoint p : m) {
                        double u = (p.x - cx) / rw, v = (p.y - ringY) / rw, r = p.size / rw;
                        all_.add(r);
                        if (v < apexV) {
                            apexV = v;
                            apexS = r;
                        }
                        if (v < -0.5) above.add(r);
                        else if (v <= 0.5 && Math.abs(u) <= 1.5) ring.add(r);
                        else if (v > boxBottomV) below.add(r);
                        if (p.t >= tCross - 0.4 && p.t <= tCross + 0.05) late.add(r);
                        else if (p.t < tCross - 0.4) early.add(r);
                        if (v >= -0.6 && v <= 0.9) minAbsU = Math.min(minAbsU, Math.abs(u));
                    }
                    double minRadial = ShotFeatures.value(session.lastFeatures(), "min_radial");
                    double nBounce = ShotFeatures.value(session.lastFeatures(), "n_bounces");
                    w.println(String.format(Locale.US, "%s,%s,%d,%s,%d,%d,\"%s\",%d,%.3f,%.0f,%.3f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%d,%d,%d,%d,%d,%.1f",
                            s.session, s.view, k, best.answer, e.made ? 1 : 0, (int) rulesMade, e.reason.replace("\"", ""), m.size(), minRadial, nBounce, minAbsU,
                            median(all_), median(above), median(ring), median(below), median(late), median(early), apexS,
                            above.size(), ring.size(), below.size(), late.size(), early.size(), rw));
                }
            }
        }
    }
}
