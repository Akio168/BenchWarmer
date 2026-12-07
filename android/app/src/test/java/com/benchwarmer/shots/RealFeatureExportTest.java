package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.tracking.BallTracker;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Writes the REAL training table for the make/miss model: every labelled session (2026-12-05 and 2026-12-07) is replayed through
 * ShotSession with the current default rules and an explicit camera placement (the camera tag in the recordings is unreliable: the
 * 12-05 side session says "center", the 12-07 side session says "behind"); each replayed attempt that matches a real label
 * (MAKE / MISS) becomes one row of {@link ShotFeatures} plus the true result and the sim-trained model's probability.
 * Output: ml/data/features_real.csv (git-ignored). Skipped when the git-ignored session files are missing.
 */
public class RealFeatureExportTest {

    private static final File ROOT = new File("../../");

    private static final class Label {
        final String answer;
        final double key;
        boolean used;

        Label(String answer, double key) {
            this.answer = answer;
            this.key = key;
        }
    }

    private static List<Double> attemptTimes(File session) throws IOException {
        List<Double> t = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(session))) {
            String line;
            while ((line = r.readLine()) != null) if (line.startsWith("#shot,")) t.add(Double.parseDouble(line.split(",")[1]));
        }
        return t;
    }

    /** labels of 2026-12-05: view,shot_no,attempt_time_key,...,YOUR_ANSWER */
    private static List<Label> labels1205(String view) throws IOException {
        List<Label> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(new File(ROOT, "docs/real_session_labels_2026-12-05.csv")))) {
            String[] h = r.readLine().replace("﻿", "").split(",");
            int ai = -1, ki = -1;
            for (int i = 0; i < h.length; i++) {
                if (h[i].startsWith("YOUR_ANSWER")) ai = i;
                if (h[i].startsWith("attempt_time_key")) ki = i;
            }
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(",", -1);
                if (p.length <= Math.max(ai, ki) || !p[0].equals(view)) continue;
                out.add(new Label(p[ai].trim(), Double.parseDouble(p[ki].trim())));
            }
        }
        return out;
    }

    /** labels of 2026-12-07: shot_no = order of the phone's "#shot" lines. */
    private static List<Label> labels1207(File session, File labelled) throws IOException {
        List<Double> times = attemptTimes(session);
        List<Label> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(labelled))) {
            String[] h = r.readLine().replace("﻿", "").split(",");
            int ti = -1;
            for (int i = 0; i < h.length; i++) if (h[i].equals("truth")) ti = i;
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(",", -1);
                int no = Integer.parseInt(p[0].trim());
                if (no >= 1 && no <= times.size()) out.add(new Label(p[ti].trim(), times.get(no - 1)));
            }
        }
        return out;
    }

    /** Same as ReplayTest.replay but with an explicit camera placement instead of the recording's tag. */
    private static ReplayTest.Result replay(File csv, CameraPosition camera) throws IOException {
        ReplayTest.Result res = new ReplayTest.Result(csv.getName().replace(".csv", ""));
        ShotSession session = new ShotSession(new ShotConfig(), new BallTracker.Config());
        String width = ReplayTest.headerValue(csv, "width");
        if (width != null) session.setFrameWidth(Integer.parseInt(width));
        session.setCameraPosition(camera);
        for (ReplayTest.Frame f : ReplayTest.allProcessedFrames(csv, ReplayTest.readDetections(csv))) {
            List<com.benchwarmer.ml.Detection> all = new ArrayList<>(f.balls);
            all.addAll(f.rims);
            ShotEvent e = session.update(f.t, all, f.moving);
            if (e != null) {
                res.events.add(e);
                res.features.add(session.lastFeatures());
            }
        }
        return res;
    }

    @Test
    public void export() throws IOException {
        File s05 = new File(ROOT, "test_videos/sessions_2026-12-06");
        File s07 = new File(ROOT, "test_videos/sessions_2026-12-07");
        File review = new File(ROOT, "test_videos/review2");
        File labs05 = new File(ROOT, "docs/real_session_labels_2026-12-05.csv");
        assumeTrue("session files / labels missing", s05.isDirectory() && s07.isDirectory() && review.isDirectory() && labs05.isFile());
        // {file, folder, view, camera, day}
        String[][] sessions = {
                {"session_20261205_173640", "05", "centre", "center", "1205"},
                {"session_20261205_174050", "05", "centre", "center", "1205"},
                {"session_20261205_174215", "05", "centre", "center", "1205"},
                {"session_20261205_174621", "05", "centre", "center", "1205"},
                {"session_20261205_174623", "05", "centre", "center", "1205"},
                {"session_20261205_180751", "05", "side", "sideline", "1205"},
                {"session_20261207_185721", "07", "side", "sideline", "1207"},
                {"session_20261207_204537", "07", "centre", "center", "1207"},
        };
        List<Label> middle05 = labels1205("middle"), side05 = labels1205("side");
        List<Label> side07 = labels1207(new File(s07, "session_20261207_185721.csv"), new File(review, "side_labelled.csv"));
        List<Label> centre07 = labels1207(new File(s07, "session_20261207_204537.csv"), new File(review, "center_labelled.csv"));
        new File(ROOT, "ml/data").mkdirs();
        StringBuilder summary = new StringBuilder();
        try (PrintWriter w = new PrintWriter(new File(ROOT, "ml/data/features_real.csv"))) {
            StringBuilder head = new StringBuilder("session,view,day,truth,sim_p");
            for (String n : ShotFeatures.NAMES) head.append(',').append(n);
            w.println(head);
            for (String[] s : sessions) {
                List<Label> labels = s[4].equals("1205") ? (s[2].equals("centre") ? middle05 : side05)
                        : (s[2].equals("centre") ? centre07 : side07);
                CameraPosition cam = s[3].equals("center") ? CameraPosition.CENTER : CameraPosition.SIDELINE;
                File csv = new File(s[1].equals("05") ? s05 : s07, s[0] + ".csv");
                ReplayTest.Result res = replay(csv, cam);
                int rows = 0, notShot = 0, unlabelled = 0;
                for (int k = 0; k < res.events.size(); k++) {
                    ShotEvent e = res.events.get(k);
                    Label best = null;
                    double bestD = 0.6;
                    for (Label l : labels) {
                        double d = Math.abs(l.key - e.attemptTime);
                        if (!l.used && d < bestD) {
                            bestD = d;
                            best = l;
                        }
                    }
                    if (best == null) {
                        unlabelled++;
                        continue;
                    }
                    best.used = true;
                    if (!best.answer.equals("MAKE") && !best.answer.equals("MISS")) {
                        notShot++;
                        continue;
                    }
                    StringBuilder line = new StringBuilder(String.format(Locale.US, "%s,%s,%s,%d,%.5f", s[0], s[2], s[4],
                            best.answer.equals("MAKE") ? 1 : 0, e.modelMakeProbability));
                    for (double v : res.features.get(k)) line.append(',').append(String.format(Locale.US, "%.6f", v));
                    w.println(line);
                    rows++;
                }
                summary.append(String.format(Locale.US, "  %-26s %-6s %-9s events %3d -> rows %3d (not-a-shot %d, unlabelled %d)%n",
                        s[0], s[2], s[3], res.events.size(), rows, notShot, unlabelled));
            }
        }
        System.out.println("\n=== RealFeatureExportTest ===\n" + summary);
    }
}
