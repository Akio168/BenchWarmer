package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Writes the REAL training table for the make/miss model: every labelled session in docs/sessions_registry.csv is replayed through ShotSession
 * with the current default rules and the registry's camera placement (the camera tag in some recordings is wrong); each replayed attempt
 * that matches a real label (MAKE / MISS) becomes one row of {@link ShotFeatures} plus the true result, the sim-trained model's probability and the app's final (live) verdict `app_made`.
 * Output: ml/data/features_real.csv (git-ignored), read by ml/scripts/train_makemiss_real.py. Skipped when the git-ignored recordings are missing.
 */
public class RealFeatureExportTest {

    @Test
    public void export() throws IOException {
        List<String> skipped = new ArrayList<>();
        List<SessionRegistry.Entry> sessions = SessionRegistry.load(skipped);
        assumeTrue("registry or session files missing", !sessions.isEmpty());
        new File(SessionRegistry.ROOT, "ml/data").mkdirs();
        StringBuilder summary = new StringBuilder();
        try (PrintWriter w = new PrintWriter(new File(SessionRegistry.ROOT, "ml/data/features_real.csv"))) {
            StringBuilder head = new StringBuilder("session,view,day,truth,sim_p,app_made");
            for (String n : ShotFeatures.NAMES) head.append(',').append(n);
            w.println(head);
            for (SessionRegistry.Entry s : sessions) {
                ReplayTest.Result res = SessionRegistry.replay(s, new ShotConfig());
                List<SessionRegistry.Label> matched = SessionRegistry.match(res.events, s.freshLabels());
                int rows = 0, notShot = 0, unlabelled = 0;
                for (int k = 0; k < res.events.size(); k++) {
                    ShotEvent e = res.events.get(k);
                    SessionRegistry.Label best = matched.get(k);
                    if (best == null) {
                        unlabelled++;
                        continue;
                    }
                    if (!best.real()) {
                        notShot++;
                        continue;
                    }
                    StringBuilder line = new StringBuilder(String.format(Locale.US, "%s,%s,%s,%d,%.5f,%d", s.session, s.view, s.day(),
                            best.answer.equals("MAKE") ? 1 : 0, e.modelMakeProbability, e.made ? 1 : 0));
                    for (double v : res.features.get(k)) line.append(',').append(String.format(Locale.US, "%.6f", v));
                    w.println(line);
                    rows++;
                }
                summary.append(String.format(Locale.US, "  %-26s %-6s %-9s events %3d -> rows %3d (not-a-shot %d, unlabelled %d)%n",
                        s.session, s.view, s.camera, res.events.size(), rows, notShot, unlabelled));
            }
        }
        System.out.println("\n=== RealFeatureExportTest ===\n" + summary + (skipped.isEmpty() ? "" : "skipped: " + skipped + "\n"));
    }
}
