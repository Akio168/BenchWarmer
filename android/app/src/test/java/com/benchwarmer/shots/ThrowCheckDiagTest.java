package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.BallTracker;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Diagnostic for the throw check: replays the three labelled sideline sessions and writes ml/data/throw_fit.csv, one row per matched attempt:
 * truth + the fit numbers of ThrowCheck.fit (acceleration in rim widths/s^2, residuals, number of points, span). Report only.
 */
public class ThrowCheckDiagTest {

    @Test
    public void report() throws IOException {
        List<SessionRegistry.Entry> sets = new ArrayList<>();
        for (SessionRegistry.Entry e : SessionRegistry.load(null)) if (e.view.equals("side")) sets.add(e);
        assumeTrue("session files / labels missing", !sets.isEmpty());
        ShotConfig cfg = new ShotConfig();
        cfg.throwCheck = false;                              // see every attempt, whatever the check would say
        new File("../../ml/data").mkdirs();
        try (PrintWriter w = new PrintWriter(new File("../../ml/data/throw_fit.csv"))) {
            w.println("session,idx,truth,app_made,reason,t_attempt,n,nAll,span,accel,rms,xRms,vRange,xRange");
            for (SessionRegistry.Entry s : sets) {
                List<SessionRegistry.Label> labels = s.freshLabels();
                ShotSession session = new ShotSession(cfg, new BallTracker.Config());
                String width = ReplayTest.headerValue(s.csv, "width");
                if (width != null) session.setFrameWidth(Integer.parseInt(width));
                session.setCameraPosition(CameraPosition.SIDELINE);
                int k = 0;
                for (ReplayTest.Frame f : ReplayTest.allProcessedFrames(s.csv, ReplayTest.readDetections(s.csv))) {
                    List<Detection> all = new ArrayList<>(f.balls);
                    all.addAll(f.rims);
                    ShotEvent e = session.update(f.t, all, f.moving);
                    if (e == null) continue;
                    SessionRegistry.Label best = null;
                    double bestD = 0.6;
                    for (SessionRegistry.Label l : labels) {
                        double d = Math.abs(l.key - e.attemptTime);
                        if (!l.used && d < bestD) {
                            bestD = d;
                            best = l;
                        }
                    }
                    k++;
                    if (best == null || session.lastRim() == null) continue;
                    best.used = true;
                    ThrowCheck.Fit fit = ThrowCheck.fit(session.lastWindow(), session.lastRim(), cfg.rimLineFraction);
                    w.println(String.format(Locale.US, "%s,%d,%s,%d,\"%s\",%.3f,%d,%d,%.3f,%.2f,%.3f,%.3f,%.2f,%.2f", s.session, k, best.answer, e.made ? 1 : 0,
                            e.reason.replace("\"", ""), e.attemptTime, fit.n, fit.nAll, fit.span, fit.accel, fit.rms, fit.xRms, fit.vRange, fit.xRange));
                }
            }
        }
    }
}
