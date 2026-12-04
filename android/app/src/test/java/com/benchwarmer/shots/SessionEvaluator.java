package com.benchwarmer.shots;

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
 * Replays a phone-format session CSV through the app's rules (ShotSession, via ReplayTest) and
 * compares the verdicts with the TRUE results.
 *
 * Where the true results come from:
 *  - simulated sessions: "#truth,<release time>,MAKE|MISS,<kind>,<distance>" lines;
 *  - real phone sessions (no #truth lines): the app's own "#shot,<attempt>,<result>,MAKE|MISS,<reason>" lines,
 *    overridden by the user's "#label,<attempt time>,MAKE|MISS|NOSHOT" corrections (the LAST label for
 *    an attempt wins; NOSHOT removes the shot). This assumes the user fixed every wrong verdict.
 *
 * Matching: a true shot is matched to the first unused app event whose attempt time lies within
 * [t - 0.3 s, t + 2.5 s] of the true time (the app's "attempt" begins when the ball rises above the rim,
 * a little AFTER the release). A true shot without an event = a MISSED ATTEMPT. An event without a true
 * shot = a FALSE ATTEMPT.
 */
final class SessionEvaluator {
    private SessionEvaluator() {
    }

    static final class Truth {
        final double t;
        final boolean made;
        final String kind;
        final double distance;

        Truth(double t, boolean made, String kind, double distance) {
            this.t = t;
            this.made = made;
            this.kind = kind;
            this.distance = distance;
        }
    }

    static final class Report {
        String camera = "unknown";
        int truthShots, trueMakes;          // what really happened
        int detected;                       // true shots the app noticed (matched)
        int makeAsMake, makeAsMiss, missAsMiss, missAsMake;   // matched pairs: truth → app verdict
        int falseAttempts;                  // app events with no true shot
        int falseNearShot;                  // ...of which within 8 s after a true shot (split / late event, e.g. after a rim bounce)
        int appMakes, appAttempts;          // what the app's score would show
        /** Per group (shot kind, distance band): {true shots, found by the app}. */
        final Map<String, int[]> groups = new java.util.TreeMap<>();

        int correct() {
            return makeAsMake + missAsMiss;
        }

        void add(Report o) {
            truthShots += o.truthShots;
            trueMakes += o.trueMakes;
            detected += o.detected;
            makeAsMake += o.makeAsMake;
            makeAsMiss += o.makeAsMiss;
            missAsMiss += o.missAsMiss;
            missAsMake += o.missAsMake;
            falseAttempts += o.falseAttempts;
            falseNearShot += o.falseNearShot;
            appMakes += o.appMakes;
            appAttempts += o.appAttempts;
            for (Map.Entry<String, int[]> e : o.groups.entrySet()) {
                int[] g = groups.computeIfAbsent(e.getKey(), k -> new int[2]);
                g[0] += e.getValue()[0];
                g[1] += e.getValue()[1];
            }
        }

        /** "attempts found" per group, e.g. "kind close 12/30 (40%)". */
        String groupLine() {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, int[]> e : groups.entrySet()) {
                sb.append(String.format(Locale.US, "%s %d/%d (%s)  ", e.getKey(), e.getValue()[1], e.getValue()[0],
                        pct(e.getValue()[1], e.getValue()[0]).trim()));
            }
            return sb.toString();
        }

        static String pct(int a, int b) {
            return b == 0 ? "  n/a" : String.format(Locale.US, "%4.0f%%", 100.0 * a / b);
        }

        /** One table row. */
        String row(String name) {
            return String.format(Locale.US,
                    "%-9s shots %4d  true makes %3s | attempts found %s | verdict right (of found) %s | right (of all) %s"
                            + " | make→miss %3d  miss→make %3d | false attempts %3d (%d near a shot) | app score %d/%d vs true %d/%d",
                    name, truthShots, pct(trueMakes, truthShots), pct(detected, truthShots), pct(correct(), detected),
                    pct(correct(), truthShots), makeAsMiss, missAsMake, falseAttempts, falseNearShot,
                    appMakes, appAttempts, trueMakes, truthShots);
        }
    }

    static List<Truth> readTruth(File csv) throws IOException {
        List<Truth> truth = new ArrayList<>();
        List<double[]> shots = new ArrayList<>();           // {attemptTime, made(1/0)} from #shot
        Map<Long, String> labels = new HashMap<>();         // attempt time in ms → last label
        try (BufferedReader r = new BufferedReader(new FileReader(csv))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(",");
                if (line.startsWith("#truth,") && p.length >= 3) {
                    truth.add(new Truth(Double.parseDouble(p[1]), p[2].equals("MAKE"),
                            p.length > 3 ? p[3] : "?", p.length > 4 ? Double.parseDouble(p[4]) : Double.NaN));
                } else if (line.startsWith("#shot,") && p.length >= 4) {
                    shots.add(new double[]{Double.parseDouble(p[1]), p[3].equals("MAKE") ? 1 : 0});
                } else if (line.startsWith("#label,") && p.length >= 3) {
                    labels.put(Math.round(Double.parseDouble(p[1]) * 1000), p[2]);
                }
            }
        }
        if (!truth.isEmpty()) return truth;
        for (double[] s : shots) {                           // real session: app verdict + user corrections
            String label = labels.get(Math.round(s[0] * 1000));
            if ("NOSHOT".equals(label)) continue;
            boolean made = label == null ? s[1] == 1 : label.equals("MAKE");
            truth.add(new Truth(s[0], made, "real", Double.NaN));
        }
        return truth;
    }

    /** One app event with its make/miss features and the matched true result (for training and evaluating the model). */
    static final class Row {
        double[] features;
        boolean rulesMade;
        double modelP = Double.NaN;     // the trained model's probability of a make (NaN = no model)
        int truth = -1;                 // 1 = true make, 0 = true miss, -1 = no true shot (a false attempt)
        String kind = "?";
        double distance = Double.NaN;
        String camera = "unknown";
    }

    /** Which true shot (index) each event belongs to, or -1: the same matching rule as {@link #evaluate}. */
    private static int[] matchEvents(List<Truth> truth, List<ShotEvent> events) {
        int[] eventToTruth = new int[events.size()];
        java.util.Arrays.fill(eventToTruth, -1);
        for (int t = 0; t < truth.size(); t++) {
            for (int i = 0; i < events.size(); i++) {
                double at = events.get(i).attemptTime;
                if (eventToTruth[i] >= 0 || at < truth.get(t).t - 0.3 || at > truth.get(t).t + 2.5) continue;
                eventToTruth[i] = t;
                break;
            }
        }
        return eventToTruth;
    }

    static List<Row> rows(File csv, ShotConfig shotCfg, com.benchwarmer.tracking.BallTracker.Config ballCfg) throws IOException {
        ReplayTest.Result replay = ReplayTest.replay(csv, shotCfg, ballCfg);
        List<Truth> truth = readTruth(csv);
        int[] match = matchEvents(truth, replay.events);
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < replay.events.size(); i++) {
            if (replay.features.get(i) == null) continue;           // no locked rim: nothing to learn from
            Row r = new Row();
            r.features = replay.features.get(i);
            r.rulesMade = replay.events.get(i).made;
            r.modelP = replay.events.get(i).modelMakeProbability;
            if (replay.camera != null) r.camera = replay.camera;
            if (match[i] >= 0) {
                Truth tr = truth.get(match[i]);
                r.truth = tr.made ? 1 : 0;
                r.kind = tr.kind;
                r.distance = tr.distance;
            }
            rows.add(r);
        }
        return rows;
    }

    static Report evaluate(File csv) throws IOException {
        return evaluate(csv, new ShotConfig(), new com.benchwarmer.tracking.BallTracker.Config());
    }

    static Report evaluate(File csv, ShotConfig shotCfg, com.benchwarmer.tracking.BallTracker.Config ballCfg) throws IOException {
        ReplayTest.Result replay = ReplayTest.replay(csv, shotCfg, ballCfg);
        List<Truth> truth = readTruth(csv);
        Report rep = new Report();
        if (replay.camera != null) rep.camera = replay.camera;
        rep.truthShots = truth.size();
        rep.appAttempts = replay.events.size();
        rep.appMakes = replay.makes();
        boolean[] used = new boolean[replay.events.size()];
        for (Truth tr : truth) {
            if (tr.made) rep.trueMakes++;
            String[] keys = {"kind " + tr.kind, Double.isNaN(tr.distance) ? "dist ?"
                    : tr.distance < 3 ? "dist <3m" : tr.distance < 6 ? "dist 3-6m" : "dist >6m"};
            for (String k : keys) rep.groups.computeIfAbsent(k, x -> new int[2])[0]++;
            for (int i = 0; i < replay.events.size(); i++) {
                ShotEvent e = replay.events.get(i);
                if (used[i] || e.attemptTime < tr.t - 0.3 || e.attemptTime > tr.t + 2.5) continue;
                used[i] = true;
                for (String k : keys) rep.groups.get(k)[1]++;
                rep.detected++;
                if (tr.made && e.made) rep.makeAsMake++;
                else if (tr.made) rep.makeAsMiss++;
                else if (e.made) rep.missAsMake++;
                else rep.missAsMiss++;
                break;
            }
        }
        for (int i = 0; i < used.length; i++) {
            if (used[i]) continue;
            rep.falseAttempts++;
            double at = replay.events.get(i).attemptTime;
            for (Truth tr : truth) {
                if (at >= tr.t - 0.3 && at <= tr.t + 8) {
                    rep.falseNearShot++;
                    break;
                }
            }
        }
        return rep;
    }
}
