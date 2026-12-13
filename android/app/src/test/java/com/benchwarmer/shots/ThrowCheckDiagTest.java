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
        List<RealLabels1213ReportTest.Set> sets = RealLabels1213ReportTest.sets();
        assumeTrue("session files / labels missing", sets != null);
        ShotConfig cfg = new ShotConfig();
        cfg.throwCheck = false;                              // see every attempt, whatever the check would say
        new File("../../ml/data").mkdirs();
        try (PrintWriter w = new PrintWriter(new File("../../ml/data/throw_fit.csv"))) {
            w.println("session,idx,truth,app_made,reason,t_attempt,n,nAll,span,accel,rms,xRms,vRange,xRange");
            for (RealLabels1213ReportTest.Set s : sets) {
                List<RealLabels1213ReportTest.Label> labels = new ArrayList<>();
                for (RealLabels1213ReportTest.Label l : s.labels) labels.add(new RealLabels1213ReportTest.Label(l.answer, l.key));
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
                    RealLabels1213ReportTest.Label best = null;
                    double bestD = 0.6;
                    for (RealLabels1213ReportTest.Label l : labels) {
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
                    w.println(String.format(Locale.US, "%s,%d,%s,%d,\"%s\",%.3f,%d,%d,%.3f,%.2f,%.3f,%.3f,%.2f,%.2f", s.name, k, best.answer, e.made ? 1 : 0,
                            e.reason.replace("\"", ""), e.attemptTime, fit.n, fit.nAll, fit.span, fit.accel, fit.rms, fit.xRms, fit.vRange, fit.xRange));
                }
            }
        }
    }
}
