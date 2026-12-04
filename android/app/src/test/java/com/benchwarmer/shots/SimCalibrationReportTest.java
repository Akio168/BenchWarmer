package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.sim.CameraModel;
import com.benchwarmer.sim.NoiseProfile;
import com.benchwarmer.sim.SimSession;

import org.junit.Test;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Does the simulator LOOK like real recordings? Prints the same few statistics for the real test-video
 * detection CSVs (test_videos/detections, skipped if missing) and for simulated sessions, side by side:
 * how often the ball and the rim are detected, the rim box size (normalised to a 640-px-wide picture)
 * and its shape, and the ball size relative to the rim.
 *
 * Be careful comparing: the real videos are short clips of mostly shots, the simulated sessions
 * include time between shots with no ball in view. The point is the order of magnitude, not a match.
 * Prints only; asserts nothing.
 */
public class SimCalibrationReportTest {

    private static final class Stats {
        double ballFrames, rimFrames, rimW640, rimAspect, ballRelRim;
    }

    private static double median(List<Double> v) {
        if (v.isEmpty()) return Double.NaN;
        Collections.sort(v);
        return v.get(v.size() / 2);
    }

    private static Stats stats(File csv) throws IOException {
        ReplayTest.Result res = ReplayTest.replay(csv);
        String widthText = ReplayTest.headerValue(csv, "width");
        double width = widthText == null ? 640 : Double.parseDouble(widthText);
        List<Double> rimW = new ArrayList<>(), aspect = new ArrayList<>(), rel = new ArrayList<>();
        for (ReplayTest.Frame f : ReplayTest.allProcessedFrames(csv, ReplayTest.readDetections(csv))) {
            for (Detection r : f.rims) {
                rimW.add(r.width() * 640 / width);
                aspect.add((double) (r.width() / r.height()));
                for (Detection b : f.balls) rel.add((double) (b.width() / r.width()));
            }
        }
        Stats s = new Stats();
        s.ballFrames = 100.0 * res.framesWithBall / res.frames;
        s.rimFrames = 100.0 * res.framesWithRim / res.frames;
        s.rimW640 = median(rimW);
        s.rimAspect = median(aspect);
        s.ballRelRim = median(rel);
        return s;
    }

    private static String line(String name, Stats s) {
        return String.format(Locale.US, "%-34s ball seen %3.0f%% | rim seen %3.0f%% | rim box width %5.1f px | width/height %4.2f | ball/rim width %4.2f",
                name, s.ballFrames, s.rimFrames, s.rimW640, s.rimAspect, s.ballRelRim);
    }

    @Test
    public void realVersusSimulated() throws IOException {
        File dir = ReplayTest.DETECTIONS_DIR;
        File[] real = dir.listFiles((d, n) -> n.endsWith(".csv"));
        assumeTrue("no real detection CSVs in " + dir.getAbsolutePath(), real != null && real.length > 0);
        StringBuilder out = new StringBuilder("\n=== Real recordings vs simulated sessions ===\n");
        for (File f : real) out.append(line("REAL " + f.getName().replace(".csv", ""), stats(f))).append('\n');
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            for (int s = 0; s < 3; s++) {
                File csv = File.createTempFile("cal_" + p.tag(), ".csv");
                try (BufferedWriter w = new BufferedWriter(new FileWriter(csv))) {
                    SimSession.generate(p, 7000 + 10L * p.ordinal() + s, 30, new NoiseProfile(), 1.0, w);
                }
                out.append(line("SIM  " + p.tag() + " #" + s, stats(csv))).append('\n');
                csv.delete();
            }
        }
        System.out.println(out);
    }
}
