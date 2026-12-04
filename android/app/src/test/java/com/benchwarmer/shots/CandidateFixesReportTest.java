package com.benchwarmer.shots;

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
import java.util.Locale;

/**
 * Compares the current rules with two candidate robustness fixes on the SAME simulated sessions:
 *   A = "persistence": an attempt only starts if the ball has been seen in >= 3 frames of its track;
 *   B = "fixed false ball": a ball-like detection that never moves for 2.5 s is ignored.
 * Run bigger with -Dsim.sessions=20 -Dsim.shots=60. Prints a table, writes build/candidate_fixes_report.txt.
 * Nothing is asserted: the real-video guard for the fixes is ReplayTest.replayRealVideos_withCandidateFixes.
 */
public class CandidateFixesReportTest {

    private static final class Variant {
        final String name;
        final ShotConfig shot = new ShotConfig();
        final BallTracker.Config ball = new BallTracker.Config();

        Variant(String name, int minHits, boolean fixedBall) {
            this.name = name;
            shot.minTrackHits = minHits;
            if (fixedBall) ball.staticSpotSec = 2.5;
        }
    }

    private static SessionEvaluator.Report run(CameraModel.Placement p, int sessions, int shots, NoiseProfile noise, Variant v)
            throws IOException {
        SessionEvaluator.Report total = new SessionEvaluator.Report();
        for (int s = 0; s < sessions; s++) {
            long seed = 1000L * (p.ordinal() + 1) + s;                       // the SAME sessions for every variant
            double skill = 0.8 + 0.8 * (sessions == 1 ? 0.5 : s / (double) (sessions - 1));
            File csv = File.createTempFile("cand_" + p.tag(), ".csv");
            try (BufferedWriter w = new BufferedWriter(new FileWriter(csv))) {
                SimSession.generate(p, seed, shots, noise, skill, w);
            }
            total.add(SessionEvaluator.evaluate(csv, v.shot, v.ball));
            csv.delete();
        }
        return total;
    }

    @Test
    public void compare() throws IOException {
        int sessions = Integer.getInteger("sim.sessions", 6);
        int shots = Integer.getInteger("sim.shots", 40);
        Variant[] variants = {
                new Variant("current rules", 1, false),
                new Variant("A3 (3 sightings)", 3, false),
                new Variant("A2 (2 sightings)", 2, false),
                new Variant("B fixed-ball", 1, true),
                new Variant("A2 + B", 2, true)};
        NoiseProfile clean = new NoiseProfile();
        clean.falseBallPerFrame = 0;
        NoiseProfile random = new NoiseProfile();
        NoiseProfile stress = new NoiseProfile();
        stress.staticFalseBallSessionProb = 1.0;
        Object[][] scenarios = {{"1. clean (no false balls)", clean},
                {"2. random false balls (3% of frames)", random},
                {"3. random false balls + a fixed false ball in every session", stress}};

        StringBuilder out = new StringBuilder(String.format(Locale.US,
                "%n=== Candidate fixes on the same simulated sessions (%d x %d = %d shots per placement and scenario) ===%n",
                sessions, shots, sessions * shots));
        out.append("columns: attempts found | verdict right (of all shots) | false attempts | make->miss | miss->make\n");
        for (Object[] sc : scenarios) {
            out.append("\n--- ").append(sc[0]).append(" ---\n");
            for (CameraModel.Placement p : CameraModel.Placement.values()) {
                for (Variant v : variants) {
                    SessionEvaluator.Report r = run(p, sessions, shots, (NoiseProfile) sc[1], v);
                    out.append(String.format(Locale.US, "%-9s %-17s found %s | right of all %s | false attempts %3d | make->miss %3d | miss->make %3d%n",
                            p.tag(), v.name, SessionEvaluator.Report.pct(r.detected, r.truthShots),
                            SessionEvaluator.Report.pct(r.correct(), r.truthShots), r.falseAttempts, r.makeAsMiss, r.missAsMake));
                }
            }
        }
        System.out.println(out);
        File f = new File("build/candidate_fixes_report.txt");
        f.getParentFile().mkdirs();
        try (PrintWriter pw = new PrintWriter(f, "UTF-8")) {
            pw.print(out);
        }
    }
}
