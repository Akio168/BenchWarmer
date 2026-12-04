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
import java.io.PrintWriter;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Writes the training table for the make/miss model: simulated sessions are replayed through the real
 * rules; each app event becomes one row of {@link ShotFeatures} plus the true result. Does nothing unless
 * -Dsim.features=<csv file> is given:
 *   gradlew testDebugUnitTest --tests *FeatureExportTest -Dsim.features=C:/.../ml/data/features.csv -Dsim.sessions=60 -Dsim.shots=60
 *
 * Every session gets a RANDOMISED detector quality (domain randomisation) so the model doesn't learn
 * one particular noise setting. Skill also varies. Seeds start at -Dsim.seed (default 50000), well away
 * from the 1000-3000 range the reports use, so reports are on sessions the model never saw.
 */
public class FeatureExportTest {

    /** A detector of random quality: every assumed number drawn from a plausible range. */
    static NoiseProfile randomNoise(Random rnd) {
        NoiseProfile n = new NoiseProfile();
        n.ballDetectMax = 0.85 + 0.12 * rnd.nextDouble();
        n.ballSizeD50 = 3.0 + 2.0 * rnd.nextDouble();
        n.netHiddenProb = 0.6 + 0.35 * rnd.nextDouble();
        n.rimDetectProb = 0.85 + 0.10 * rnd.nextDouble();
        n.falseBallPerFrame = rnd.nextBoolean() ? 0 : 0.03 * rnd.nextDouble();
        n.ballBoxScale = 1.0 + 0.4 * rnd.nextDouble();
        return n;
    }

    @Test
    public void exportFeatures() throws IOException {
        String path = System.getProperty("sim.features", "");
        assumeTrue("set -Dsim.features=<csv file> to export the training table", !path.isEmpty());
        int sessions = Integer.getInteger("sim.sessions", 60);
        int shots = Integer.getInteger("sim.shots", 60);
        long seedBase = Long.getLong("sim.seed", 50_000L);
        File out = new File(path);
        out.getParentFile().mkdirs();
        int rowsWritten = 0;
        try (PrintWriter w = new PrintWriter(new BufferedWriter(new FileWriter(out)))) {
            StringBuilder head = new StringBuilder("session,placement,kind,distance,matched,label");
            for (String n : ShotFeatures.NAMES) head.append(',').append(n);
            w.println(head);
            for (CameraModel.Placement p : CameraModel.Placement.values()) {
                for (int s = 0; s < sessions; s++) {
                    long seed = seedBase + 1000L * p.ordinal() + s;
                    Random rnd = new Random(seed * 31 + 7);
                    double skill = 0.7 + 1.1 * rnd.nextDouble();
                    File csv = File.createTempFile("feat_" + p.tag(), ".csv");
                    try (BufferedWriter bw = new BufferedWriter(new FileWriter(csv))) {
                        SimSession.generate(p, seed, shots, randomNoise(rnd), skill, bw);
                    }
                    List<SessionEvaluator.Row> rows = SessionEvaluator.rows(csv, new ShotConfig(), new BallTracker.Config());
                    csv.delete();
                    for (SessionEvaluator.Row r : rows) {
                        StringBuilder line = new StringBuilder(String.format(Locale.US, "%s_%04d,%s,%s,%.2f,%d,%d",
                                p.tag(), s, p.tag(), r.kind, r.distance, r.truth >= 0 ? 1 : 0, Math.max(r.truth, 0)));
                        for (double v : r.features) line.append(',').append(String.format(Locale.US, "%.5f", v));
                        w.println(line);
                        rowsWritten++;
                    }
                }
            }
        }
        System.out.println("wrote " + rowsWritten + " rows to " + out.getAbsolutePath());
    }
}
