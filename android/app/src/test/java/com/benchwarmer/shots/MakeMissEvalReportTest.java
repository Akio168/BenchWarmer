package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.sim.CameraModel;
import com.benchwarmer.sim.NoiseProfile;
import com.benchwarmer.sim.SimSession;
import com.benchwarmer.tracking.BallTracker;

import org.junit.Test;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Rules vs the trained make/miss model, measured in JAVA (the code that runs in the app):
 *  1. on FRESH simulated sessions (seeds 1000-3000, never used for training) per placement;
 *  2. on the real test videos, as COUNTS (the ground truth we have for them is "x makes, y misses").
 * Prints only. Sessions here use the default detector noise (the training used randomised noise).
 */
public class MakeMissEvalReportTest {

    @Test
    public void rulesVersusModel() throws IOException {
        assumeTrue("no model trained yet", MakeMissModel.loadDefault() != null);
        int sessions = Integer.getInteger("sim.sessions", 10);
        int shots = Integer.getInteger("sim.shots", 40);
        StringBuilder out = new StringBuilder("\n=== Make/miss: rules vs trained model, on FRESH simulated sessions ("
                + sessions + " x " + shots + " per placement) ===\n");
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            int n = 0, rulesOk = 0, modelOk = 0, sure = 0, falseAttempts = 0;
            for (int s = 0; s < sessions; s++) {
                File csv = File.createTempFile("mm_" + p.tag(), ".csv");
                double skill = 0.8 + 0.8 * s / Math.max(1, sessions - 1);
                try (BufferedWriter w = new BufferedWriter(new FileWriter(csv))) {
                    SimSession.generate(p, 1000L * (p.ordinal() + 1) + s, shots, new NoiseProfile(), skill, w);
                }
                for (SessionEvaluator.Row r : SessionEvaluator.rows(csv, new ShotConfig(), new BallTracker.Config())) {
                    if (r.truth < 0) {
                        falseAttempts++;
                        continue;
                    }
                    n++;
                    if ((r.rulesMade ? 1 : 0) == r.truth) rulesOk++;
                    if ((r.modelP > 0.5 ? 1 : 0) == r.truth) modelOk++;
                    if (Math.abs(r.modelP - 0.5) >= 0.3) sure++;
                }
                csv.delete();
            }
            out.append(String.format(Locale.US, "%-9s shots noticed %4d | rules right %5.1f%% | model right %5.1f%% | model sure on %4.1f%% | (false attempts ignored: %d)%n",
                    p.tag(), n, 100.0 * rulesOk / n, 100.0 * modelOk / n, 100.0 * sure / n, falseAttempts));
        }

        File dir = ReplayTest.DETECTIONS_DIR;
        File[] real = dir.listFiles((d, nm) -> nm.endsWith(".csv"));
        if (real != null && real.length > 0) {
            Map<String, int[]> truth = ReplayTest.groundTruth();
            out.append("\n=== The same on the REAL test videos (counts: makes/misses) ===\n");
            for (File f : real) {
                int[] t = truth.get(f.getName().replace(".csv", ""));
                if (t == null) continue;
                ReplayTest.Result r = ReplayTest.replay(f);
                int mm = 0, mx = 0;
                for (ShotEvent e : r.events) {
                    if (e.modelMakeProbability > 0.5) mm++;
                    else mx++;
                }
                out.append(String.format(Locale.US, "%-30s truth %d/%d | rules %d/%d | model %d/%d%n",
                        r.name, t[0], t[1], r.makes(), r.misses(), mm, mx));
            }
        }
        System.out.println(out);
    }
}
