package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * THE scoreboard: replays every labelled session in docs/sessions_registry.csv with the CURRENT default rules and compares each counted attempt
 * with the developer's labels. Report only (never fails); skipped when the git-ignored recordings are missing. Per session, then per view:
 *
 *   events    attempts the app counted          real     labelled MAKE/MISS shots      found   real shots the app counted as an attempt
 *   lost      real shots the app never counted  notshot  "not a shot" attempts still counted (nsMake = of them counted as a MAKE)
 *   app       real shots with the right verdict (of 'found') by the current app (default settings)
 *   rules     the same with the rules alone (model overrule and rim-rattle rule off); a shot the variant does not find counts as wrong
 *   sim       the sim-trained make/miss model alone (probability >= 0.5), on the shots the app found
 *   real*     the SHADOW model trained on real shots (model2) alone; IN-SAMPLE for every session registered before 2026-12-14
 *   fakeMake / fakeMiss   wrong verdicts of the app: real MISS called MAKE / real MAKE called MISS
 *   own att / att found   the developer's own attempt total (registry column own_attempts) and found/own_attempts
 *
 * Compare settings without editing code: -Dscore.cfg=throwCheck=false,rimRattleBounces=0 (any public ShotConfig field, comma separated) changes
 * the "app" column; -Dscore.only=12-13 (a substring of the session name or date) limits the sessions. Run:
 *   gradlew.bat testDebugUnitTest --tests "*ScoreboardReportTest" -i   (the table is also written to ml/data/scoreboard.txt)
 */
public class ScoreboardReportTest {

    private static final class Tally {
        int events, real, found, lost, notShot, notShotMake, appRight, rulesRight, simRight, realRight, fakeMake, fakeMiss, ownAttempts, ownFound;
        boolean hasOwn;

        void add(Tally o) {
            events += o.events;
            real += o.real;
            found += o.found;
            lost += o.lost;
            notShot += o.notShot;
            notShotMake += o.notShotMake;
            appRight += o.appRight;
            rulesRight += o.rulesRight;
            simRight += o.simRight;
            realRight += o.realRight;
            fakeMake += o.fakeMake;
            fakeMiss += o.fakeMiss;
            if (o.hasOwn) {
                hasOwn = true;
                ownAttempts += o.ownAttempts;
                ownFound += o.ownFound;
            }
        }
    }

    private static Map<Double, ShotEvent> byLabel(SessionRegistry.Entry e, List<ShotEvent> events) {
        List<SessionRegistry.Label> labels = e.freshLabels();
        List<SessionRegistry.Label> matched = SessionRegistry.match(events, labels);
        Map<Double, ShotEvent> map = new HashMap<>();
        for (int i = 0; i < events.size(); i++) if (matched.get(i) != null) map.put(matched.get(i).key, events.get(i));
        return map;
    }

    private static Tally score(SessionRegistry.Entry e, String overrides) throws IOException {
        ShotConfig app = SessionRegistry.config(overrides);
        ShotConfig rules = SessionRegistry.config(overrides);
        rules.modelDecidesOffCentre = false;
        rules.rimRattleBounces = 0;
        ReplayTest.Result appRun = SessionRegistry.replay(e, app), rulesRun = SessionRegistry.replay(e, rules);
        Map<Double, ShotEvent> appMap = byLabel(e, appRun.events), rulesMap = byLabel(e, rulesRun.events);
        Tally t = new Tally();
        t.events = appRun.events.size();
        for (SessionRegistry.Label l : e.labels) {
            ShotEvent a = appMap.get(l.key), r = rulesMap.get(l.key);
            if (!l.real()) {
                if (a != null) {
                    t.notShot++;
                    if (a.made) t.notShotMake++;
                }
                continue;
            }
            t.real++;
            boolean truth = l.answer.equals("MAKE");
            if (r != null && r.made == truth) t.rulesRight++;
            if (a == null) {
                t.lost++;
                continue;
            }
            t.found++;
            if (a.made == truth) t.appRight++;
            else if (a.made) t.fakeMake++;
            else t.fakeMiss++;
            boolean simMade = Double.isNaN(a.modelMakeProbability) ? a.made : a.modelMakeProbability >= 0.5;
            if (simMade == truth) t.simRight++;
            boolean realMade = Double.isNaN(a.modelRealProbability) ? a.made : a.modelRealProbability >= 0.5;
            if (realMade == truth) t.realRight++;
        }
        if (e.ownAttempts >= 0) {
            t.hasOwn = true;
            t.ownAttempts = e.ownAttempts;
            t.ownFound = t.found;
        }
        return t;
    }

    private static String pct(int a, int b) {
        return b == 0 ? "   -" : String.format(Locale.US, "%3.0f%%", 100.0 * a / b);
    }

    private static String line(String name, Tally t) {
        String own = t.hasOwn ? String.format(Locale.US, "%4d %s", t.ownAttempts, pct(t.ownFound, t.ownAttempts)) : "   -    -";
        return String.format(Locale.US, "%-34s %6d %5d %5d %4d %7d %5d %9s %9s %9s %10s %5d %5d %s%n", name, t.events, t.real, t.found, t.lost, t.notShot,
                t.notShotMake, t.appRight + "/" + t.found + " " + pct(t.appRight, t.found), t.rulesRight + "/" + t.found + " " + pct(t.rulesRight, t.found),
                t.simRight + "/" + t.found + " " + pct(t.simRight, t.found), t.realRight + "/" + t.found + " " + pct(t.realRight, t.found),
                t.fakeMake, t.fakeMiss, own);
    }

    @Test
    public void scoreboard() throws IOException {
        List<String> skipped = new ArrayList<>();
        List<SessionRegistry.Entry> all = SessionRegistry.load(skipped);
        assumeTrue("registry or session files missing", !all.isEmpty());
        String only = System.getProperty("score.only");
        String overrides = System.getProperty("score.cfg");
        StringBuilder out = new StringBuilder(String.format(Locale.US, "%n=== Scoreboard: every labelled session, current default rules%s ===%n",
                overrides == null ? "" : " + overrides [" + overrides + "]"));
        out.append(String.format(Locale.US, "%-34s %6s %5s %5s %4s %7s %5s %9s %9s %9s %10s %5s %5s %s%n", "session", "events", "real", "found", "lost", "notshot",
                "nsMk", "app", "rules", "sim", "real*", "fMake", "fMiss", "own att / att found"));
        Map<String, Tally> perView = new LinkedHashMap<>();
        Tally total = new Tally();
        for (SessionRegistry.Entry e : all) {
            if (only != null && !e.session.contains(only) && !e.date.contains(only)) continue;
            Tally t = score(e, overrides);
            out.append(line(e.session.replace("session_", "") + " " + e.view + "/" + e.camera, t));
            perView.computeIfAbsent(e.view, k -> new Tally()).add(t);
            total.add(t);
        }
        out.append("-- per view\n");
        for (Map.Entry<String, Tally> v : perView.entrySet()) out.append(line(v.getKey(), v.getValue()));
        out.append(line("ALL", total));
        if (!skipped.isEmpty()) out.append("skipped (recording or label file missing): ").append(skipped).append('\n');
        out.append("app/rules/sim = verdicts right of the real shots the app found (a shot a variant does not find counts as wrong); ")
                .append("sim = make/miss model alone (>= 0.5); see ScoreboardReportTest for the column meanings.\n")
                .append("real* = the SHADOW model trained on real shots (model2, alone, >= 0.5). WARNING: on every session registered up to 2026-12-13 it is IN-SAMPLE\n")
                .append("(trained on these very shots), so this column is NOT evidence of accuracy there; the honest numbers are the leave-one-session-out tables in docs/makemiss_model.md.\n")
                .append("TRUE TEST = the NEXT session: label it, ingest it (docs/session_workflow.md) and read its row: real* vs app vs rules vs sim on shots the shadow model never saw\n")
                .append("(the recording also has model2=p on every #shot line). Adopt it only if it beats the app there and does not contradict the held-out numbers.\n");
        System.out.println(out);
        File dir = new File(SessionRegistry.ROOT, "ml/data");
        dir.mkdirs();
        try (PrintWriter w = new PrintWriter(new File(dir, "scoreboard.txt"))) {
            w.print(out);
        }
    }
}
