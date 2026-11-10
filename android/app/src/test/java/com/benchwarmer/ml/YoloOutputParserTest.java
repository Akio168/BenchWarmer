package com.benchwarmer.ml;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

public class YoloOutputParserTest {

    private static final int INPUT = 320;
    private static final String[] LABELS = {"ball", "rim"};
    /** A square 320×320 "camera frame" means the letterbox does nothing: model px = frame px. */
    private static final Letterbox IDENTITY = new Letterbox(INPUT, INPUT, INPUT);

    @Test
    public void anchorCountFor320() {
        assertEquals(2100, YoloOutputParser.anchorCount(320));
        assertEquals(3549, YoloOutputParser.anchorCount(416));
    }

    /** Builds a raw-layout output [4 + classes, anchors] with every score 0. */
    private static float[] emptyRaw(int numClasses) {
        return new float[(4 + numClasses) * YoloOutputParser.anchorCount(INPUT)];
    }

    /** Writes one candidate box (normalized cx, cy, w, h) into a raw-layout output. */
    private static void putRaw(float[] out, int anchor, float cx, float cy, float w, float h,
                               int cls, float score) {
        int n = YoloOutputParser.anchorCount(INPUT);
        out[anchor] = cx;
        out[n + anchor] = cy;
        out[2 * n + anchor] = w;
        out[3 * n + anchor] = h;
        out[(4 + cls) * n + anchor] = score;
    }

    @Test
    public void rawLayout_normalizedCoords_areScaledToPixels() {
        float[] out = emptyRaw(2);
        putRaw(out, 10, 0.5f, 0.5f, 0.25f, 0.25f, 1, 0.9f);

        List<Detection> dets = YoloOutputParser.parse(out, INPUT, LABELS, 0.5f, 0.5f, IDENTITY);

        assertEquals(1, dets.size());
        Detection d = dets.get(0);
        assertEquals("rim", d.label);
        assertEquals(0.9f, d.score, 1e-6);
        assertEquals(120f, d.left, 1e-3);   // (0.5 - 0.125) * 320
        assertEquals(200f, d.right, 1e-3);  // (0.5 + 0.125) * 320
    }

    @Test
    public void rawLayout_lowScoresAreDropped() {
        float[] out = emptyRaw(2);
        putRaw(out, 5, 0.5f, 0.5f, 0.1f, 0.1f, 0, 0.3f);
        assertTrue(YoloOutputParser.parse(out, INPUT, LABELS, 0.5f, 0.5f, IDENTITY).isEmpty());
    }

    @Test
    public void rawLayout_overlappingSameClassBoxesAreMerged_differentClassesKept() {
        float[] out = emptyRaw(2);
        putRaw(out, 1, 0.50f, 0.50f, 0.2f, 0.2f, 0, 0.9f);
        putRaw(out, 2, 0.51f, 0.50f, 0.2f, 0.2f, 0, 0.8f); // almost the same box → suppressed
        putRaw(out, 3, 0.50f, 0.50f, 0.2f, 0.2f, 1, 0.7f); // same place, other class → kept

        List<Detection> dets = YoloOutputParser.parse(out, INPUT, LABELS, 0.5f, 0.5f, IDENTITY);

        assertEquals(2, dets.size());
        assertEquals(0.9f, dets.get(0).score, 1e-6);
        assertEquals("rim", dets.get(1).label);
    }

    @Test
    public void endToEndLayout_isParsedWithoutNms() {
        // Rows of x1, y1, x2, y2, score, classId (normalized). 300 rows like YOLO26; most empty.
        float[] out = new float[300 * 6];
        float[] row0 = {0.1f, 0.2f, 0.3f, 0.4f, 0.8f, 0f};
        float[] row1 = {0.5f, 0.5f, 0.6f, 0.6f, 0.95f, 1f};
        System.arraycopy(row0, 0, out, 0, 6);
        System.arraycopy(row1, 0, out, 6, 6);

        List<Detection> dets = YoloOutputParser.parse(out, INPUT, LABELS, 0.5f, 0.5f, IDENTITY);

        assertEquals(2, dets.size());
        assertEquals("rim", dets.get(0).label); // sorted best-first
        assertEquals(32f, dets.get(1).left, 1e-3);
        assertEquals(128f, dets.get(1).bottom, 1e-3);
    }

    @Test
    public void endToEndLayout_pixelCoordsAreKeptAsIs() {
        float[] out = new float[300 * 6];
        float[] row0 = {32f, 64f, 96f, 128f, 0.9f, 0f};
        System.arraycopy(row0, 0, out, 0, 6);

        Detection d = YoloOutputParser.parse(out, INPUT, LABELS, 0.5f, 0.5f, IDENTITY).get(0);

        assertEquals(32f, d.left, 1e-3);
        assertEquals(128f, d.bottom, 1e-3);
    }

    @Test
    public void letterboxIsUndone() {
        // Portrait 480×640 frame → scale 0.5, 40 px padding on each side in model space.
        Letterbox lb = new Letterbox(480, 640, INPUT);
        float[] out = new float[300 * 6];
        float[] row0 = {40f, 0f, 280f, 320f, 0.9f, 0f}; // exactly the non-padded area
        System.arraycopy(row0, 0, out, 0, 6);

        Detection d = YoloOutputParser.parse(out, INPUT, LABELS, 0.5f, 0.5f, lb).get(0);

        assertEquals(0f, d.left, 1e-3);
        assertEquals(480f, d.right, 1e-3);
        assertEquals(640f, d.bottom, 1e-3);
    }

    @Test(expected = IllegalArgumentException.class)
    public void unknownLayoutThrows() {
        YoloOutputParser.parse(new float[7], INPUT, LABELS, 0.5f, 0.5f, IDENTITY);
    }

    @Test
    public void iou() {
        Detection a = new Detection(0, "a", 1f, 0, 0, 10, 10);
        Detection b = new Detection(0, "b", 1f, 5, 0, 15, 10);
        assertEquals(50f / 150f, Detection.iou(a, b), 1e-6);
        assertEquals(0f, Detection.iou(a, new Detection(0, "c", 1f, 20, 20, 30, 30)), 1e-6);
        assertEquals(1, YoloOutputParser.nonMaxSuppression(Arrays.asList(a, a), 0.5f).size());
    }
}
