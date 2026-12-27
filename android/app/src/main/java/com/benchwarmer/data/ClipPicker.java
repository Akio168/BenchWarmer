package com.benchwarmer.data;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Chooses which of a session's saved shot pictures to show, and where the action in them is. Plain Java. */
public final class ClipPicker {

    private static final int MAX_GAP = 3;             // pictures of one shot are at most this many camera frames apart
    private static final int MIN_RUN = 8, LONGEST_TAKEN = 40;

    private ClipPicker() { }

    /**
     * Where in a session recording the made shots are, oldest first: {first frame, last frame, rim} of each, from a second before the
     * ball rose above the rim to just after the verdict; rim is the hoop's middle in thousandths of the picture width, or -1. The player's own correction ("#label") wins over the app's "#shot" verdict.
     */
    public static List<int[]> madeShots(Reader recording) throws IOException {
        List<double[]> frames = new ArrayList<>();                  // {frame, time}, in time order
        Map<String, Double> results = new LinkedHashMap<>();        // attempt time -> result time
        Map<String, String> verdicts = new HashMap<>();
        Map<Integer, Double> rims = new HashMap<>();                // frame -> rim middle, pixels
        double width = 640;
        BufferedReader in = new BufferedReader(recording);
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            String[] v = line.split(",", 9);
            if (line.startsWith("#source")) {
                for (String part : line.split(",")) if (part.startsWith("width=")) width = Double.parseDouble(part.substring(6));
            }
            if (line.startsWith("#shot,") && v.length >= 4) {
                results.put(v[1], Double.parseDouble(v[2]));
                if (!verdicts.containsKey(v[1])) verdicts.put(v[1], v[3]);
            } else if (line.startsWith("#label,") && v.length >= 3) {
                verdicts.put(v[1], v[2]);
            } else if (v.length >= 3 && v[2].equals("-1")) {        // the one marker row every frame has
                frames.add(new double[]{Integer.parseInt(v[0]), Double.parseDouble(v[1])});
            } else if (v.length >= 7 && v[2].equals("1")) {         // a rim box: ...,score,x1,y1,x2,y2
                rims.put(Integer.parseInt(v[0]), (Double.parseDouble(v[4]) + Double.parseDouble(v[6])) / 2);
            }
        }
        List<int[]> made = new ArrayList<>();
        for (Map.Entry<String, Double> shot : results.entrySet()) {
            if (!"MAKE".equals(verdicts.get(shot.getKey()))) continue;
            double from = Double.parseDouble(shot.getKey()) - 1.0, to = shot.getValue() + 0.4;
            int first = -1, last = -1;
            for (double[] f : frames) {
                if (f[1] < from || f[1] > to) continue;
                if (first < 0) first = (int) f[0];
                last = (int) f[0];
            }
            if (first < 0) continue;
            double rim = 0;
            int seen = 0;
            for (int f = first; f <= last; f++) {
                Double x = rims.get(f);
                if (x != null) {
                    rim += x;
                    seen++;
                }
            }
            made.add(new int[]{first, last, seen == 0 ? -1 : (int) Math.round(1000 * rim / seen / width)});
        }
        return made;
    }

    /** The longest unbroken run of "f<frame>_clip.jpg" names between two frames (one shot), thinned to at most {@code max}; empty if there is none. */
    public static List<String> shotRun(String[] names, int firstFrame, int lastFrame, int max) {
        TreeMap<Integer, String> byFrame = new TreeMap<>();
        for (String n : names) {
            if (!n.matches("f\\d{1,9}_clip\\.jpg")) continue;
            int frame = Integer.parseInt(n.substring(1, n.indexOf('_')));
            if (frame >= firstFrame && frame <= lastFrame) byFrame.put(frame, n);
        }
        List<String> best = new ArrayList<>(), run = new ArrayList<>();
        int previous = -100;
        for (int frame : byFrame.keySet()) {
            if (frame - previous > MAX_GAP) run = new ArrayList<>();
            run.add(byFrame.get(frame));
            if (run.size() > best.size()) best = run;
            previous = frame;
        }
        if (best.size() < MIN_RUN) return new ArrayList<>();
        int taken = Math.min(best.size(), LONGEST_TAKEN), count = Math.min(taken, max);
        List<String> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(best.get(count == 1 ? 0 : i * (taken - 1) / (count - 1)));
        return out;
    }

    /**
     * The column where the picture changes from frame to frame (the shooter and the ball), for cropping an upright strip. It is the
     * middle one of all the changes (a median), so the big moving body wins over the small ball flying far to one side.
     *
     * @param frames small grey versions of the pictures, one value per pixel, row by row
     * @return the column, or half the width if nothing moves
     */
    public static int motionColumn(int[][] frames, int width) {
        long[] change = new long[width];
        long total = 0;
        for (int f = 1; f < frames.length; f++) {
            for (int i = 0; i < frames[f].length; i++) {
                int d = Math.abs(frames[f][i] - frames[f - 1][i]);
                if (d < 25) continue;                           // noise and light changes
                change[i % width] += d;
                total += d;
            }
        }
        long soFar = 0;
        for (int x = 0; x < width && total > 0; x++) {
            soFar += change[x];
            if (soFar * 2 >= total) return x;
        }
        return width / 2;
    }
}
