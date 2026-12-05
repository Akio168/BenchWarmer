package com.benchwarmer.ml;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class PoseYoloParserTest {

    private static final int N = 1344, SIZE = 256;

    /** Writes one candidate into a channel-first output tensor. pixels = false → 0..1 coordinates. */
    private static void put(float[] out, int i, float cx, float cy, float w, float h, float score, float[][] kps, boolean pixels) {
        float s = pixels ? 1f : 1f / SIZE;
        out[i] = cx * s;
        out[N + i] = cy * s;
        out[2 * N + i] = w * s;
        out[3 * N + i] = h * s;
        out[4 * N + i] = score;
        for (int k = 0; k < 17; k++) {
            out[(5 + 3 * k) * N + i] = kps[k][0] * s;
            out[(6 + 3 * k) * N + i] = kps[k][1] * s;
            out[(7 + 3 * k) * N + i] = kps[k][2];
        }
    }

    private static float[][] points(float cx, float cy) {
        float[][] k = new float[17][3];
        for (int i = 0; i < 17; i++) k[i] = new float[]{cx + i, cy + 2 * i, 0.9f};
        return k;
    }

    @Test
    public void decodesPixelCoordinates() {
        float[] out = new float[PoseYoloParser.CHANNELS * N];
        put(out, 100, 128, 128, 60, 120, 0.9f, points(120, 70), true);
        List<PoseYoloParser.Person> people = PoseYoloParser.parse(out, SIZE, 0.3f, 0.5f);
        assertEquals(1, people.size());
        PoseYoloParser.Person p = people.get(0);
        assertEquals(0.9f, p.score, 1e-5);
        assertEquals(98f, p.x1, 1e-3);
        assertEquals(68f, p.y1, 1e-3);
        assertEquals(158f, p.x2, 1e-3);
        assertEquals(120f + 5, p.kx[5], 1e-3);
        assertEquals(70f + 10, p.ky[5], 1e-3);
        assertEquals(0.9f, p.kc[5], 1e-5);
    }

    @Test
    public void decodesNormalizedCoordinates() {
        float[] out = new float[PoseYoloParser.CHANNELS * N];
        put(out, 7, 128, 128, 60, 120, 0.8f, points(120, 70), false);
        PoseYoloParser.Person p = PoseYoloParser.parse(out, SIZE, 0.3f, 0.5f).get(0);
        assertEquals(98f, p.x1, 0.01);
        assertEquals(125f, p.kx[5], 0.01);
        assertEquals(80f, p.ky[5], 0.01);
    }

    @Test
    public void overlappingCandidatesAreMergedAndDistinctPeopleKept() {
        float[] out = new float[PoseYoloParser.CHANNELS * N];
        put(out, 10, 60, 128, 40, 100, 0.9f, points(50, 80), true);
        put(out, 11, 62, 128, 40, 100, 0.7f, points(52, 80), true);      // same person, worse box
        put(out, 12, 200, 128, 40, 100, 0.6f, points(190, 80), true);    // someone else
        List<PoseYoloParser.Person> people = PoseYoloParser.parse(out, SIZE, 0.3f, 0.5f);
        assertEquals(2, people.size());
        assertEquals(0.9f, people.get(0).score, 1e-5);
        assertEquals(0.6f, people.get(1).score, 1e-5);
    }

    @Test
    public void lowScoresAreDropped() {
        float[] out = new float[PoseYoloParser.CHANNELS * N];
        put(out, 5, 128, 128, 60, 120, 0.1f, points(120, 70), true);
        assertTrue(PoseYoloParser.parse(out, SIZE, 0.3f, 0.5f).isEmpty());
    }

    @Test(expected = IllegalArgumentException.class)
    public void wrongSizeIsRejected() {
        PoseYoloParser.parse(new float[100], SIZE, 0.3f, 0.5f);
    }
}
