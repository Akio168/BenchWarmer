package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.tracking.BallTracker;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Replays the real 2026-12-05 sessions (middle = centre camera, side) through ShotSession with different settings and
 * compares every counted attempt with the developer's labels (docs/real_session_labels_2026-12-05.csv):
 * how many false attempts (NOT_A_SHOT) remain, how many real shots are lost, how many verdicts are right.
 * Report only. Skipped when the session files are not there (they are git-ignored).
 */
public class RealLabelsReportTest {

    private static final File SESSIONS = new File("../../test_videos/sessions_2026-12-06");
    private static final File LABELS = new File("../../docs/real_session_labels_2026-12-05.csv");
    private static final String[] MIDDLE = {"session_20261205_173640", "session_20261205_174050", "session_20261205_174215",
            "session_20261205_174621", "session_20261205_174623"};
    private static final String[] SIDE = {"session_20261205_180751"};

    private static final class Label {
        final String view, answer;
        final double key;

        Label(String view, String answer, double key) {
            this.view = view;
            this.answer = answer;
            this.key = key;
        }
    }

    private static List<Label> readLabels() throws IOException {
        List<Label> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(LABELS))) {
            String header = r.readLine();
            String[] h = header.replace("﻿", "").split(",");
            int vi = 0, ai = -1, ki = -1;
            for (int i = 0; i < h.length; i++) {
                if (h[i].startsWith("YOUR_ANSWER")) ai = i;
                if (h[i].startsWith("attempt_time_key")) ki = i;
            }
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(",", -1);
                if (p.length <= Math.max(ai, ki)) continue;
                out.add(new Label(p[vi], p[ai].trim(), Double.parseDouble(p[ki].trim())));
            }
        }
        return out;
    }

    private static final class Score {
        int events, matchedReal, matchedNot, unlabelled, lost, right, rightWithCentre;
        int realTotal;
    }

    private static Score run(String[] files, String view, List<Label> labels, ShotConfig cfg, BallTracker.Config ballCfg) throws IOException {
        Score s = new Score();
        List<Label> mine = new ArrayList<>();
        for (Label l : labels) if (l.view.equals(view)) mine.add(l);
        for (Label l : mine) if (!l.answer.equals("NOT_A_SHOT")) s.realTotal++;
        boolean[] used = new boolean[mine.size()];
        for (String f : files) {
            ReplayTest.Result res = ReplayTest.replay(new File(SESSIONS, f + ".csv"), cfg, ballCfg);
            for (ShotEvent e : res.events) {
                s.events++;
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
                    s.unlabelled++;
                    continue;
                }
                used[best] = true;
                Label l = mine.get(best);
                if (l.answer.equals("NOT_A_SHOT")) {
                    s.matchedNot++;
                } else {
                    s.matchedReal++;
                    if (e.made == l.answer.equals("MAKE")) s.right++;
                }
            }
        }
        for (int i = 0; i < mine.size(); i++) if (!used[i] && !mine.get(i).answer.equals("NOT_A_SHOT")) s.lost++;
        return s;
    }

    @Test
    public void report() throws IOException {
        assumeTrue("session files / labels missing", SESSIONS.isDirectory() && LABELS.isFile());
        List<Label> labels = readLabels();
        StringBuilder out = new StringBuilder(String.format(Locale.US, "%n=== Real sessions vs the developer's labels (%d labels) ===%n", labels.size()));
        String[][] variants = {
                {"live rules (centre rule OFF)", "0", "0", "0"},
                {"A: ball seen in >= 2 frames", "2", "0", "0"},
                {"A: ball seen in >= 3 frames", "3", "0", "0"},
                {"B: ignore a ball that never moves (2.5 s)", "1", "1", "0"},
                {"A2 + B", "2", "1", "0"},
        };
        for (String view : new String[]{"middle", "side"}) {
            String[] files = view.equals("middle") ? MIDDLE : SIDE;
            out.append(String.format(Locale.US, "-- %s view%n", view));
            out.append(String.format(Locale.US, "   %-42s %7s %9s %9s %10s %6s %9s%n", "setting", "events", "real hit", "false hit", "unlabelled", "lost", "verdicts"));
            for (String[] v : variants) {
                ShotConfig cfg = new ShotConfig();
                cfg.lostBallNearRimIsMakeAtCentre = false;
                cfg.minTrackHits = Integer.parseInt(v[1]);
                BallTracker.Config bc = new BallTracker.Config();
                if (v[2].equals("1")) bc.staticSpotSec = 2.5;
                Score s = run(files, view, labels, cfg, bc);
                out.append(String.format(Locale.US, "   %-42s %7d %4d/%-4d %9d %10d %6d %5d/%-3d%n", v[0], s.events, s.matchedReal, s.realTotal,
                        s.matchedNot, s.unlabelled, s.lost, s.right, s.matchedReal));
            }
        }
        System.out.println(out);
    }
}
