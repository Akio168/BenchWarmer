package com.benchwarmer.dribble;

import com.benchwarmer.ml.Detection;

/**
 * Finds an ORANGE basketball by its colour, so it still works when the ball is a motion-blurred smear that the YOLO detector misses.
 *
 * Why: in the dribble trainer the ball is big (about 80 px at 640) and moves fast. YOLO (trained on small, sharp shot balls) found it in
 * only 23-36 % of the frames of the 2026-12-14 rounds, but the ball is the only large orange object in the picture and blur does not
 * remove a colour. A colour blob is found in about 94 % of those pictures (see docs/dribble_detector_v1.md).
 *
 * How it works, on a SMALL copy of the picture (160 px wide; the caller scales the frame down):
 *  1. A pixel is "ball coloured" if its hue is in [hueLow, hueHigh] and it is saturated and bright enough (HSV, hue in 0..179 like OpenCV).
 *  2. A small morphological "open" removes isolated pixels, a "close" fills the white seams / holes of a blurred ball.
 *  3. The connected blobs are filtered by size and shape (compact: not a thin streak, mostly filled); the best one is the ball.
 *
 * Adaptive colour: {@link #learn} looks at the pixels inside a CONFIDENT YOLO ball box and moves the hue range to where that ball
 * really is (a brown indoor ball, a different light), so the fixed numbers are only the starting point.
 *
 * Plain Java, no Android imports (unit-tested). Not thread-safe; reuses its arrays, so call it from one thread (the analysis thread).
 */
public final class ColorBallFinder {

    /** Starting colour range (measured on the 2026-12-14 pictures: ball hue median 6, 5 % to 95 % = 4..15). */
    public static final int DEFAULT_HUE_LOW = 3, DEFAULT_HUE_HIGH = 18;
    public static final int SAT_MIN = 100, VAL_MIN = 100;

    private int hueLow = DEFAULT_HUE_LOW, hueHigh = DEFAULT_HUE_HIGH;

    // The ball may be this big / small on the 160 px wide picture (about 10-26 px for an 80 px ball at 640 px; floor contact cuts it).
    private static final int MIN_AREA = 40, MAX_SIDE = 60, MIN_SIDE = 6;
    private static final double MIN_ASPECT = 0.45, MIN_FILL = 0.40;

    private byte[] mask = new byte[0], tmp = new byte[0];
    private int[] stack = new int[0];
    private int cap;

    // Colour learning: histogram of the hues seen inside confident ball boxes.
    private final int[] hueHist = new int[180];
    private int hueSamples;
    private boolean learned;

    public int hueLow() {
        return hueLow;
    }

    public int hueHigh() {
        return hueHigh;
    }

    public boolean hasLearned() {
        return learned;
    }

    /** Back to the starting colour range (call it at the start of a round or when the ball changes). */
    public void resetColour() {
        hueLow = DEFAULT_HUE_LOW;
        hueHigh = DEFAULT_HUE_HIGH;
        java.util.Arrays.fill(hueHist, 0);
        hueSamples = 0;
        learned = false;
    }

    /**
     * @param argb the small picture, packed ARGB ints (like android.graphics.Color), row by row
     * @return the best ball-coloured blob as a "ballcolor" Detection in the pixels of this small picture, or null
     */
    public Detection find(int[] argb, int w, int h) {
        ensure(w * h);
        for (int i = 0; i < w * h; i++) mask[i] = isBallColour(argb[i]) ? (byte) 1 : 0;
        open3(w, h);
        close5(w, h);
        return bestBlob(w, h);
    }

    /**
     * Learns the ball colour from a confident detection: the middle of {@code box} (in pixels of this small picture) is sampled.
     * After enough samples the hue range becomes [5th percentile - 1, 95th percentile + 2] (at least 8 wide, inside 0..25).
     */
    public void learn(int[] argb, int w, int h, float left, float top, float right, float bottom) {
        float bw = right - left, bh = bottom - top;
        int x0 = Math.max(0, (int) (left + bw * 0.25f)), x1 = Math.min(w, (int) (right - bw * 0.25f));
        int y0 = Math.max(0, (int) (top + bh * 0.25f)), y1 = Math.min(h, (int) (bottom - bh * 0.25f));
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                int p = argb[y * w + x];
                int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
                int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
                if (max < 80 || (max - min) * 255 < 80 * max) continue;        // too dark or too grey to have a reliable hue
                hueHist[hue(r, g, b, max, min)]++;
                hueSamples++;
            }
        }
        if (hueSamples < 600) return;
        int lo = percentile(0.05), hi = percentile(0.95);
        int newLow = Math.max(0, lo - 1), newHigh = Math.min(25, hi + 2);
        if (newHigh - newLow < 8) newHigh = Math.min(25, newLow + 8);
        hueLow = newLow;
        hueHigh = newHigh;
        learned = true;
        // Keep a moving picture of the colour: halve the counts so later (e.g. different light) samples count too.
        for (int i = 0; i < hueHist.length; i++) hueHist[i] /= 2;
        hueSamples /= 2;
    }

    private int percentile(double q) {
        long target = (long) (hueSamples * q), sum = 0;
        for (int i = 0; i < hueHist.length; i++) {
            sum += hueHist[i];
            if (sum > target) return i;
        }
        return hueHist.length - 1;
    }

    private boolean isBallColour(int p) {
        int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
        int max = Math.max(r, Math.max(g, b));
        if (max < VAL_MIN) return false;
        int min = Math.min(r, Math.min(g, b));
        if ((max - min) * 255 < SAT_MIN * max) return false;                 // saturation = (max-min)/max*255 < SAT_MIN
        int hu = hue(r, g, b, max, min);
        return hu >= hueLow && hu <= hueHigh;
    }

    /** Hue on OpenCV's 0..179 scale (degrees / 2). Needs max > min. */
    static int hue(int r, int g, int b, int max, int min) {
        int d = max - min;
        if (d == 0) return 0;
        int hDeg6;                                                           // hue in 1/60 units * d, kept in integers
        if (max == r) hDeg6 = 30 * (g - b) / d;
        else if (max == g) hDeg6 = 60 + 30 * (b - r) / d;
        else hDeg6 = 120 + 30 * (r - g) / d;
        if (hDeg6 < 0) hDeg6 += 180;
        return hDeg6 % 180;
    }

    private void ensure(int n) {
        if (n > cap) {
            cap = n;
            mask = new byte[n];
            tmp = new byte[n];
            stack = new int[n];
        }
    }

    /** Opening with a 3x3 square: erode then dilate (removes specks). */
    private void open3(int w, int h) {
        erode(mask, tmp, w, h, 1);
        dilate(tmp, mask, w, h, 1);
    }

    /** Closing with a 5x5 square: dilate then erode (fills the seams of a blurred ball). */
    private void close5(int w, int h) {
        dilate(mask, tmp, w, h, 2);
        erode(tmp, mask, w, h, 2);
    }

    private static void erode(byte[] src, byte[] dst, int w, int h, int r) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                byte v = 1;
                for (int dy = -r; dy <= r && v == 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;                          // outside counts as "set": do not shrink away from the border
                    for (int dx = -r; dx <= r; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= w) continue;
                        if (src[yy * w + xx] == 0) {
                            v = 0;
                            break;
                        }
                    }
                }
                dst[y * w + x] = v;
            }
        }
    }

    private static void dilate(byte[] src, byte[] dst, int w, int h, int r) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                byte v = 0;
                for (int dy = -r; dy <= r && v == 0; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -r; dx <= r; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= w) continue;
                        if (src[yy * w + xx] != 0) {
                            v = 1;
                            break;
                        }
                    }
                }
                dst[y * w + x] = v;
            }
        }
    }

    /** Connected blobs (4-neighbours, flood fill with an explicit stack); returns the best ball-like one. */
    private Detection bestBlob(int w, int h) {
        double bestScore = 0;
        int bl = 0, bt = 0, br = 0, bb = 0;
        boolean found = false;
        for (int start = 0; start < w * h; start++) {
            if (mask[start] != 1) continue;
            int sp = 0, area = 0, minX = w, maxX = -1, minY = h, maxY = -1;
            stack[sp++] = start;
            mask[start] = 2;                                                 // 2 = visited
            while (sp > 0) {
                int p = stack[--sp];
                int x = p % w, y = p / w;
                area++;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                if (x > 0 && mask[p - 1] == 1) { mask[p - 1] = 2; stack[sp++] = p - 1; }
                if (x < w - 1 && mask[p + 1] == 1) { mask[p + 1] = 2; stack[sp++] = p + 1; }
                if (y > 0 && mask[p - w] == 1) { mask[p - w] = 2; stack[sp++] = p - w; }
                if (y < h - 1 && mask[p + w] == 1) { mask[p + w] = 2; stack[sp++] = p + w; }
            }
            int bw = maxX - minX + 1, bh = maxY - minY + 1;
            int big = Math.max(bw, bh), small = Math.min(bw, bh);
            if (area < MIN_AREA || big > MAX_SIDE || small < MIN_SIDE) continue;
            double fill = area / (double) (bw * bh), aspect = small / (double) big;
            if (aspect < MIN_ASPECT || fill < MIN_FILL) continue;
            double score = area * fill * aspect;
            if (score > bestScore) {
                bestScore = score;
                bl = minX;
                bt = minY;
                br = maxX + 1;
                bb = maxY + 1;
                found = true;
            }
        }
        return found ? new Detection(3, "ballcolor", 0.40f, bl, bt, br, bb) : null;
    }
}
