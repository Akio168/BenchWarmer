package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.tracking.BallTracker;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Replays the 2026-12-07 sessions (side = 185721, centre = 204537) through ShotSession with different settings and compares
 * every counted attempt with the developer's labels (test_videos/review2/*_labelled.csv, shot_no = order of the "#shot" lines
 * the phone wrote). Report only; skipped when the git-ignored files are missing.
 */
public class RealLabels1207ReportTest {

    private static final File SESSIONS = new File("../../test_videos/sessions_2026-12-07");
    private static final File REVIEW = new File("../../test_videos/review2");

    private static final class Label {
        final String answer;
        final double key;
        int no;

        Label(String answer, double key) {
            this.answer = answer;
            this.key = key;
        }
    }

    /** attempt times of the phone's own "#shot" lines, in order (shot_no 1 = first). */
    private static List<Double> attemptTimes(File session) throws IOException {
        List<Double> t = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(session))) {
            String line;
            while ((line = r.readLine()) != null) if (line.startsWith("#shot,")) t.add(Double.parseDouble(line.split(",")[1]));
        }
        return t;
    }

    private static List<Label> labels(File session, File labelled) throws IOException {
        List<Double> times = attemptTimes(session);
        List<Label> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(labelled))) {
            String[] h = r.readLine().replace("﻿", "").split(",");
            int ni = 0, ti = -1;
            for (int i = 0; i < h.length; i++) if (h[i].equals("truth")) ti = i;
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(",", -1);
                int no = Integer.parseInt(p[ni].trim());
                if (no >= 1 && no <= times.size()) { Label l = new Label(p[ti].trim(), times.get(no - 1)); l.no = no; out.add(l); }
            }
        }
        return out;
    }

    private static String run(File session, List<Label> mine, ShotConfig cfg, BallTracker.Config ballCfg, String name) throws IOException {
        StringBuilder fl = new StringBuilder(), ls = new StringBuilder(), wr = new StringBuilder();
        int events = 0, realHit = 0, falseHit = 0, unlabelled = 0, lost = 0, right = 0, realTotal = 0;
        for (Label l : mine) if (!l.answer.equals("NOT_A_SHOT")) realTotal++;
        boolean[] used = new boolean[mine.size()];
        ReplayTest.Result res = ReplayTest.replay(session, cfg, ballCfg);
        for (ShotEvent e : res.events) {
            events++;
            int best = -1;
            double bestD = 0.6;
            for (int i = 0; i < mine.size(); i++) {
                double d = Math.abs(mine.get(i).key - e.attemptTime);
                if (!used[i] && d < bestD) {
                    bestD = d;
                    best = i;
                }
            }
            if (best < 0) {
                unlabelled++;
                continue;
            }
            used[best] = true;
            Label l = mine.get(best);
            if (l.answer.equals("NOT_A_SHOT")) { falseHit++; fl.append(l.no).append(' '); }
            else {
                realHit++;
                if (e.made == l.answer.equals("MAKE")) right++; else wr.append(l.no).append(' ');
            }
        }
        for (int i = 0; i < mine.size(); i++) if (!used[i] && !mine.get(i).answer.equals("NOT_A_SHOT")) { lost++; ls.append(mine.get(i).no).append(' '); }
        return String.format(Locale.US, "   %-44s %7d %4d/%-4d %9d %10d %6d %5d/%-3d%n", name, events, realHit, realTotal, falseHit, unlabelled, lost, right, realHit) + String.format(Locale.US, "        false: %s| lost: %s| wrong: %s%n", fl, ls, wr);
    }

    @Test
    public void report() throws IOException {
        File sideCsv = new File(SESSIONS, "session_20261207_185721.csv"), centreCsv = new File(SESSIONS, "session_20261207_204537.csv");
        File sideLab = new File(REVIEW, "side_labelled.csv"), centreLab = new File(REVIEW, "center_labelled.csv");
        assumeTrue("files missing", sideCsv.isFile() && centreCsv.isFile() && sideLab.isFile() && centreLab.isFile());
        StringBuilder out = new StringBuilder(String.format(Locale.US, "%n=== 2026-12-07 sessions vs the developer's labels ===%n"));
        Object[][] variants = {
                {"live rules (as in the app)", false, 0, false, false},
                {"centre rule OFF", true, 0, false, false},
                {"A: ball seen in >= 2 frames", false, 2, false, false},
                {"B: ignore a ball that never moves", false, 0, true, false},
                {"A2 + B", false, 2, true, false},
                {"A2 + B + centre rule OFF", true, 2, true, false},
        };
        String[] names = {"side", "centre"};
        File[] csvs = {sideCsv, centreCsv}, labs = {sideLab, centreLab};
        for (int k = 0; k < 2; k++) {
            List<Label> mine = labels(csvs[k], labs[k]);
            out.append(String.format(Locale.US, "-- %s view (%d labels)%n", names[k], mine.size()));
            out.append(String.format(Locale.US, "   %-44s %7s %9s %9s %10s %6s %9s%n", "setting", "events", "real hit", "false hit", "unlabelled", "lost", "verdicts"));
            for (Object[] v : variants) {
                ShotConfig cfg = new ShotConfig();
                cfg.lostBallNearRimIsMakeAtCentre = !(Boolean) v[1];
                cfg.minTrackHits = (Integer) v[2];
                BallTracker.Config bc = new BallTracker.Config();
                if ((Boolean) v[3]) bc.staticSpotSec = 2.5;
                out.append(run(csvs[k], mine, cfg, bc, (String) v[0]));
            }
        }
        System.out.println(out);
    }
}
