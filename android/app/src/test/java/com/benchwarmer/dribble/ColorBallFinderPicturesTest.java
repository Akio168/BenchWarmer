package com.benchwarmer.dribble;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.BufferedInputStream;
import java.io.FileInputStream;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;


/**
 * Runs the Java colour finder over the clean dribble pictures saved on 2026-12-14 (git-ignored, test_videos/dribble_frames_1214/; the pictures are shrunk to 160x120 by a Python script into small160_<round>.bin because Android unit tests have no image library) and
 * compares with what YOLO found in the same frames (from the recordings). Skipped when the pictures are missing.
 * The Python prototype found a blob in 94 % of these pictures; the Java port must be in the same range.
 */
public class ColorBallFinderPicturesTest {

    private static final File FRAMES = new File("../../test_videos/dribble_frames_1214");
    private static final File CSVS = new File("../../test_videos/dribble");
    private static final String[] ROUNDS = {"184736", "184902", "184929", "185008", "185058"};

    private static Map<Integer, float[]> yoloBest(File csv) throws IOException {
        Map<Integer, float[]> best = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new FileReader(csv))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#") || line.startsWith("frame")) continue;
                String[] p = line.split(",");
                if (p.length < 8 || !p[2].equals("0")) continue;
                float s = Float.parseFloat(p[3]);
                if (s < 0.30f) continue;
                int fr = Integer.parseInt(p[0]);
                float[] cur = best.get(fr);
                if (cur == null || s > cur[0]) best.put(fr, new float[]{s, Float.parseFloat(p[4]), Float.parseFloat(p[5]), Float.parseFloat(p[6]), Float.parseFloat(p[7])});
            }
        }
        return best;
    }

    @Test
    public void report() throws IOException {
        assumeTrue("pictures missing", FRAMES.isDirectory());
        int n = 0, blob = 0, yolo = 0, either = 0, agree = 0, both = 0;
        for (String round : ROUNDS) {
            File bin = new File(FRAMES, "small160_" + round + ".bin");
            File csv = new File(CSVS, "dribble_20261214_" + round + ".csv");
            if (!bin.isFile() || !csv.isFile()) continue;
            Map<Integer, float[]> y = yoloBest(csv);
            ColorBallFinder finder = new ColorBallFinder();
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(bin)))) {
              byte[] rgb = new byte[160 * 120 * 3];
              int[] px = new int[160 * 120];
              while (true) {
                int frame;
                try {
                    frame = in.readInt();
                } catch (java.io.EOFException e) {
                    break;
                }
                in.readFully(rgb);
                for (int i = 0; i < px.length; i++) px[i] = 0xFF000000 | ((rgb[3 * i] & 255) << 16) | ((rgb[3 * i + 1] & 255) << 8) | (rgb[3 * i + 2] & 255);
                int[] size = {160, 120, 4};
                Detection d = finder.find(px, size[0], size[1]);
                float[] yb = y.get(frame);
                n++;
                if (d != null) blob++;
                if (yb != null) yolo++;
                if (d != null || yb != null) either++;
                if (d != null && yb != null) {
                    both++;
                    float f = size[2];
                    Detection a = new Detection(3, "b", 1, d.left * f, d.top * f, d.right * f, d.bottom * f);
                    Detection b = new Detection(0, "b", 1, yb[1], yb[2], yb[3], yb[4]);
                    if (Detection.iou(a, b) > 0.3f) agree++;
                }
              }
            }
        }
        System.out.println(String.format(Locale.US, "%n=== Java colour finder on the saved dribble pictures ===%npictures %d | blob %d (%.0f%%) | YOLO>=.30 %d (%.0f%%) | either %d | both %d, agree (IoU>0.3) %d%n",
                n, blob, 100.0 * blob / n, yolo, 100.0 * yolo / n, either, both, agree));
        assertTrue("the Java port should find a blob in most pictures (Python prototype: 94 %)", blob >= 0.85 * n);
    }
}
