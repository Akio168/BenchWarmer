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

/**
 * How well do the CURRENT RULES (ShotSession/ShotDetector) judge simulated shots from each camera
 * placement? Prints a table (and writes build/sim_report.txt). Run bigger with:
 *   gradlew testDebugUnitTest --tests *SimRulesReportTest -Dsim.sessions=10 -Dsim.shots=60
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

    @Test
    public void rulesAccuracyPerPlacement() throws IOException {
        int sessions = Integer.getInteger("sim.sessions", 4);
        int shots = Integer.getInteger("sim.shots", 30);
        StringBuilder out = new StringBuilder("\n=== Rules vs simulated shots (" + sessions + " sessions x " + shots + " shots) ===\n");
        NoiseProfile clean = new NoiseProfile();
        clean.staticFalseBallSessionProb = 0;                 // ablation: what if there is never a fixed false "ball"?
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            SessionEvaluator.Report r = runPlacement(p, sessions, shots, new NoiseProfile());
            out.append(r.row(p.tag())).append('\n');
            out.append("          attempts found by group: ").append(r.groupLine()).append('\n');
            assertEquals(sessions * shots, r.truthShots);
            assertTrue(p + ": the app should notice at least some shots", r.detected > 0);
        }
        out.append("\n--- same, but with NO fixed false ball in any session ---\n");
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            SessionEvaluator.Report r = runPlacement(p, sessions, shots, clean);
            out.append(r.row(p.tag())).append('\n');
            out.append("          attempts found by group: ").append(r.groupLine()).append('\n');
        }
        System.out.println(out);
        File f = new File("build/sim_report.txt");
        f.getParentFile().mkdirs();
        try (PrintWriter pw = new PrintWriter(f, "UTF-8")) {
            pw.print(out);
        }
    }
}
