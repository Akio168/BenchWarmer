package com.benchwarmer.dribble;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Replays recorded dribble sessions (dribble_*.csv from the phone, pulled with adb into <repo>/test_videos/dribble/) through DribbleCounter and
 * prints how many bounces it finds next to the number the phone counted live. Compare both with the developer's own count of the round.
 * Report only; skipped when there are no files.
 */
public class DribbleReplayReportTest {

    private static final File DIR = new File("../../test_videos/dribble");

    @Test
    public void report() throws IOException {
        File[] files = DIR.listFiles((d, n) -> n.startsWith("dribble_") && n.endsWith(".csv"));
        assumeTrue("no dribble recordings in " + DIR, files != null && files.length > 0);
        StringBuilder out = new StringBuilder(String.format(Locale.US, "%n=== Dribble recordings replayed through DribbleCounter ===%n"));
        for (File f : files) {
            int liveBounces = 0;
            List<Double> times = new ArrayList<>();
            List<List<Detection>> frames = new ArrayList<>();
            List<List<Detection>> colour = new ArrayList<>();         // class 3 = ball found by colour (newer files); used only when YOLO has none
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("#bounce,")) {
                        liveBounces++;
                    } else if (line.startsWith("#") || line.startsWith("frame")) {
                        continue;
                    } else {
                        String[] p = line.split(",");
                        if (p.length < 8) continue;
                        if (p[2].equals("-1")) {
                            times.add(Double.parseDouble(p[1]));
                            frames.add(new ArrayList<>());
                            colour.add(new ArrayList<>());
                        } else if (p[2].equals("3") && !frames.isEmpty()) {
                            colour.get(colour.size() - 1).add(new Detection(3, "ballcolor", Float.parseFloat(p[3]), Float.parseFloat(p[4]),
                                    Float.parseFloat(p[5]), Float.parseFloat(p[6]), Float.parseFloat(p[7])));
                        } else if (p[2].equals("0") && !frames.isEmpty() && Float.parseFloat(p[3]) >= 0.30f) {   // the app's counter only gets >= 0.30; newer files also hold weaker detections
                            frames.get(frames.size() - 1).add(new Detection(0, "ball", Float.parseFloat(p[3]), Float.parseFloat(p[4]),
                                    Float.parseFloat(p[5]), Float.parseFloat(p[6]), Float.parseFloat(p[7])));
                        }
                    }
                }
            }
            DribbleCounter c = new DribbleCounter();
            DribbleCounter yoloOnly = new DribbleCounter();
            for (int i = 0; i < times.size(); i++) {
                yoloOnly.update(times.get(i), frames.get(i));
                // as the app does: the colour blob only when YOLO has no confident ball in this frame
                c.update(times.get(i), frames.get(i).isEmpty() ? colour.get(i) : frames.get(i));
            }
            double seconds = times.isEmpty() ? 0 : times.get(times.size() - 1) - times.get(0);
            out.append(String.format(Locale.US, "%s: %d frames, %.0f s, counted live %d, replay %d (YOLO only: %d)%n", f.getName(), times.size(), seconds,
                    liveBounces, c.count(), yoloOnly.count()));
        }
        System.out.println(out);
    }
}
