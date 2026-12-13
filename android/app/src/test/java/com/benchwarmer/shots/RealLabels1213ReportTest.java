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
 * The three labelled SIDELINE sessions (12-05 side, 12-07 side, 12-13 sideline) replayed with an explicit sideline camera:
 * per session how many real shots are right, how many "not a shot" attempts are still counted (and how many of those as makes), how many real
 * shots are lost. Also writes ml/data/diag_side.csv (every matched attempt with its features) for analysis. Report only; skipped when the
 * git-ignored files are missing.
 */
public class RealLabels1213ReportTest {

    private static final File ROOT = new File("../../");

    static final class Label {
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

    private static List<Label> labels1205() throws IOException {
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
                if (p.length <= Math.max(ai, ki) || !p[0].equals("side")) continue;
                out.add(new Label(p[ai].trim(), Double.parseDouble(p[ki].trim())));
            }
        }
        return out;
    }

    /** shot_no = order of the phone's "#shot" lines; the truth column is named "truth". */
    private static List<Label> labelsByOrder(File session, File labelled) throws IOException {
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

    /** Same as ReplayTest.replay with an explicit camera placement (the recordings' tags are unreliable). */
    static ReplayTest.Result replay(File csv, CameraPosition camera, ShotConfig cfg) throws IOException {
        ReplayTest.Result res = new ReplayTest.Result(csv.getName().replace(".csv", ""));
        ShotSession session = new ShotSession(cfg, new BallTracker.Config());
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

    static final class Set {
        final String name;
        final File csv;
        final List<Label> labels;

        Set(String name, File csv, List<Label> labels) {
            this.name = name;
            this.csv = csv;
            this.labels = labels;
        }
    }

    static List<Set> sets() throws IOException {
        File s05 = new File(ROOT, "test_videos/sessions_2026-12-06"), s07 = new File(ROOT, "test_videos/sessions_2026-12-07");
        File s13 = new File(ROOT, "test_videos/sessions_2026-12-13");
        File r2 = new File(ROOT, "test_videos/review2"), r3 = new File(ROOT, "test_videos/review3");
        File f05 = new File(s05, "session_20261205_180751.csv"), f07 = new File(s07, "session_20261207_185721.csv");
        File f13 = new File(s13, "session_20261213_173538.csv");
        File l05 = new File(ROOT, "docs/real_session_labels_2026-12-05.csv"), l07 = new File(r2, "side_labelled.csv");
        File l13 = new File(r3, "sideline_1213_labelled.csv");
        if (!(f05.isFile() && f07.isFile() && f13.isFile() && l05.isFile() && l07.isFile() && l13.isFile())) return null;
        List<Set> out = new ArrayList<>();
        out.add(new Set("12-05 side", f05, labels1205()));
        out.add(new Set("12-07 side", f07, labelsByOrder(f07, l07)));
        out.add(new Set("12-13 sideline", f13, labelsByOrder(f13, l13)));
        return out;
    }

    /** The features do not depend on these rules; the CSV is written with the 'before' rules so that the verdict column shows the pre-fix result. */
    private static ShotConfig diagCfg() {
        ShotConfig c = new ShotConfig();
        c.modelMakeMaxRadial = 0;
        c.rimRattleBounces = 0;
        return c;
    }

    static String run(ShotConfig cfg, String name) throws IOException {
        StringBuilder out = new StringBuilder(String.format(Locale.US, "-- %s%n   %-16s %6s %7s %9s %5s %9s %9s %9s %8s%n", name, "session", "events",
                "real", "right", "lost", "notshot", "notshot", "fakemake", "fakemiss"));
        out.append(String.format(Locale.US, "   %-16s %6s %7s %9s %5s %9s %9s %9s %8s%n", "", "", "labels", "of matched", "", "counted", "as make", "", ""));
        int tr = 0, trr = 0, tl = 0, tns = 0, tnsm = 0, tfm = 0, tfn = 0;
        for (Set s : sets()) {
            List<Label> labels = new ArrayList<>();
            for (Label l : s.labels) labels.add(new Label(l.answer, l.key));
            ReplayTest.Result res = replay(s.csv, CameraPosition.SIDELINE, cfg);
            int realTotal = 0, matchedReal = 0, right = 0, ns = 0, nsMake = 0, fakeMake = 0, fakeMiss = 0;
            for (Label l : labels) if (!l.answer.equals("NOT_A_SHOT")) realTotal++;
            for (ShotEvent e : res.events) {
                Label best = null;
                double bestD = 0.6;
                for (Label l : labels) {
                    double d = Math.abs(l.key - e.attemptTime);
                    if (!l.used && d < bestD) {
                        bestD = d;
                        best = l;
                    }
                }
                if (best == null) continue;
                best.used = true;
                if (best.answer.equals("NOT_A_SHOT")) {
                    ns++;
                    if (e.made) nsMake++;
                } else {
                    matchedReal++;
                    boolean truthMake = best.answer.equals("MAKE");
                    if (e.made == truthMake) right++;
                    else if (e.made) fakeMake++;
                    else fakeMiss++;
                }
            }
            out.append(String.format(Locale.US, "   %-16s %6d %7d %5d/%-5d %5d %9d %9d %9d %8d%n", s.name, res.events.size(), realTotal, right, matchedReal,
                    realTotal - matchedReal, ns, nsMake, fakeMake, fakeMiss));
            tr += realTotal;
            trr += right;
            tl += realTotal - matchedReal;
            tns += ns;
            tnsm += nsMake;
            tfm += fakeMake;
            tfn += fakeMiss;
        }
        out.append(String.format(Locale.US, "   %-16s %6s %7d %5d       %5d %9d %9d %9d %8d%n", "ALL", "", tr, trr, tl, tns, tnsm, tfm, tfn));
        return out.toString();
    }

    @Test
    public void report() throws IOException {
        assumeTrue("session files / labels missing", sets() != null);
        StringBuilder out = new StringBuilder(String.format(Locale.US, "%n=== Sideline sessions vs the developer's labels ===%n"));
        ShotConfig before = new ShotConfig();                              // the rules of 2026-12-08 (model overrules, no guard, no rattle rule)
        before.modelMakeMaxRadial = 0;
        before.rimRattleBounces = 0;
        out.append(run(before, "before: model overrules, no guard, no rattle rule"));
        ShotConfig fix1 = new ShotConfig();
        fix1.rimRattleBounces = 0;
        out.append(run(fix1, "fix 1 only: model make-overrule needs the ball near the ring"));
        ShotConfig noThrow = new ShotConfig();
        noThrow.throwCheck = false;
        out.append(run(noThrow, "fix 1 + fix 2: + rim-rattle make -> miss (throw check OFF)"));
        out.append(run(new ShotConfig(), "fix 1 + 2 + 3 (current defaults): + real-throw check"));
        ShotConfig fix2 = new ShotConfig();
        fix2.modelMakeMaxRadial = 0;
        out.append(run(fix2, "fix 2 only"));
        ShotConfig rulesOnly = new ShotConfig();
        rulesOnly.modelDecidesOffCentre = false;
        rulesOnly.rimRattleBounces = 0;
        out.append(run(rulesOnly, "rules alone (no model overrule), for reference"));
        System.out.println(out);
        // every matched attempt with its features, for analysis (git-ignored)
        new File(ROOT, "ml/data").mkdirs();
        try (PrintWriter w = new PrintWriter(new File(ROOT, "ml/data/diag_side.csv"))) {
            StringBuilder head = new StringBuilder("session,shot_idx,truth,app_made,reason,t_attempt,t_result,p");
            for (String n : ShotFeatures.NAMES) head.append(',').append(n);
            w.println(head);
            for (Set s : sets()) {
                List<Label> labels = new ArrayList<>();
                for (Label l : s.labels) labels.add(new Label(l.answer, l.key));
                ReplayTest.Result res = replay(s.csv, CameraPosition.SIDELINE, diagCfg());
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
                    if (best == null) continue;
                    best.used = true;
                    StringBuilder line = new StringBuilder(String.format(Locale.US, "%s,%d,%s,%d,\"%s\",%.3f,%.3f,%.4f", s.name, k, best.answer, e.made ? 1 : 0,
                            e.reason.replace("\"", ""), e.attemptTime, e.resultTime, e.modelMakeProbability));
                    for (double v : res.features.get(k)) line.append(',').append(String.format(Locale.US, "%.5f", v));
                    w.println(line);
                }
            }
        }
    }
}
