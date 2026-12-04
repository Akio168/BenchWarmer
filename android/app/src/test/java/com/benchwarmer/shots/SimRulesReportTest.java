package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.sim.CameraModel;
import com.benchwarmer.sim.NoiseProfile;
import com.benchwarmer.sim.SimSession;

import org.junit.Test;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Locale;

/**
 * How well do the CURRENT RULES (ShotSession/ShotDetector) judge simulated shots from each camera
 * placement? Prints a table (and writes build/sim_report.txt). Three scenarios:
 *  1. clean: no false balls at all (the comparison between placements);
 *  2. random false balls in 3 % of frames (an assumed rate);
 *  3. stress: scenario 2 plus a fixed false "ball" (one that never moves) in EVERY session.
 *
 * Quick regression check (default): 4 sessions x 30 shots per placement. For numbers worth quoting use
 *   gradlew testDebugUnitTest --tests *SimRulesReportTest -Dsim.sessions=20 -Dsim.shots=60
 * (1,200 shots per placement; the margin of error of a share like 85 % is then about +-2 %, and about
 * +-6 % at the default size, more for the per-distance groups).
 *
 * READ THE NUMBERS CAREFULLY: they are for COMPARING placements and finding where the rules break,
 * not absolute accuracy. They depend on the assumptions in sim/NoiseProfile (see docs/simulator.md);
 * only real recorded sessions tell the true accuracy. Only loose sanity checks are asserted.
 */
public class SimRulesReportTest {

    static SessionEvaluator.Report runPlacement(CameraModel.Placement p, int sessions, int shots, NoiseProfile noise)
            throws IOException {
        SessionEvaluator.Report total = new SessionEvaluator.Report();
        total.camera = p.tag();
        for (int s = 0; s < sessions; s++) {
            long seed = 1000L * (p.ordinal() + 1) + s;
            double skill = 0.8 + 0.8 * (sessions == 1 ? 0.5 : s / (double) (sessions - 1));   // good ... beginner
            File csv = File.createTempFile("sim_" + p.tag(), ".csv");
            try (BufferedWriter w = new BufferedWriter(new FileWriter(csv))) {
                SimSession.generate(p, seed, shots, noise, skill, w);
            }
            total.add(SessionEvaluator.evaluate(csv));
            csv.delete();
        }
        return total;
    }

    private static void table(StringBuilder out, String title, NoiseProfile noise, int sessions, int shots) throws IOException {
        out.append("\n--- ").append(title).append(" ---\n");
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            SessionEvaluator.Report r = runPlacement(p, sessions, shots, noise);
            out.append(r.row(p.tag())).append('\n');
            out.append("          attempts found by group: ").append(r.groupLine()).append('\n');
            assertEquals(sessions * shots, r.truthShots);
            assertTrue(p + ": the app should notice at least some shots", r.detected > 0);
        }
    }

    @Test
    public void rulesAccuracyPerPlacement() throws IOException {
        int sessions = Integer.getInteger("sim.sessions", 4);
        int shots = Integer.getInteger("sim.shots", 30);
        int n = sessions * shots;
        StringBuilder out = new StringBuilder(String.format(Locale.US,
                "%n=== Rules vs simulated shots (%d sessions x %d shots = %d per placement; 95%% margin of error of an 85%% share: +-%.1f%%) ===%n",
                sessions, shots, n, 196 * Math.sqrt(0.85 * 0.15 / n)));
        NoiseProfile clean = new NoiseProfile();
        clean.falseBallPerFrame = 0;
        table(out, "1. clean: no false balls at all (the comparison between placements)", clean, sessions, shots);
        table(out, "2. random false balls: 3% of frames get a random ball-like box (assumed rate)", new NoiseProfile(), sessions, shots);
        NoiseProfile stress = new NoiseProfile();
        stress.staticFalseBallSessionProb = 1.0;
        table(out, "3. stress: scenario 2 plus a fixed false ball (never moves) in EVERY session", stress, sessions, shots);
        System.out.println(out);
        File f = new File("build/sim_report.txt");
        f.getParentFile().mkdirs();
        try (PrintWriter pw = new PrintWriter(f, "UTF-8")) {
            pw.print(out);
        }
    }
}
