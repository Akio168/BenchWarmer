package com.benchwarmer.ml;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Decodes the output of an Ultralytics YOLO-pose model (e.g. yolo26n-pose, exported by 06_export_pose) into people with
 * 17 body points.
 *
 * Output layout: [1, 56, N], stored channel by channel (all values of channel 0 first, then channel 1, ...):
 *   channels 0-3   box centre x, centre y, width, height
 *   channel  4     person score
 *   channels 5-55  17 points x (x, y, confidence): nose, eyes, ears, shoulders, elbows, wrists, hips, knees, ankles
 * N = 1344 candidate boxes for a 256 px input (756 for 192).
 * Coordinates are either model-input pixels or 0..1; we look at the numbers to tell which (as {@link YoloOutputParser} does).
 *
 * Everything here is in MODEL-INPUT coordinates. Mapping back to the camera picture (crop + letterbox) is done by the caller
 * (see {@link PoseConvert}). Plain Java, no Android imports → tested in PoseYoloParserTest.
 */
public final class PoseYoloParser {

    public static final int KEYPOINTS = 17;
    public static final int CHANNELS = 5 + 3 * KEYPOINTS;                     // 56

    /** COCO point order → MediaPipe landmark number (so the rest of the app, built on MediaPipe's 33, can draw them). */
    public static final int[] COCO_TO_MEDIAPIPE = {0, 2, 5, 7, 8, 11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28};

    private PoseYoloParser() {
    }

    /** One detected person, in model-input pixels. */
    public static final class Person {
        public final float score;
        public final float x1, y1, x2, y2;
        public final float[] kx = new float[KEYPOINTS], ky = new float[KEYPOINTS], kc = new float[KEYPOINTS];

        Person(float score, float x1, float y1, float x2, float y2) {
            this.score = score;
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
        }

        float area() {
            return Math.max(0, x2 - x1) * Math.max(0, y2 - y1);
        }
    }

    /**
     * @param out            the output tensor, flattened
     * @param inputSize      model input size in pixels (256, 192, ...)
     * @param scoreThreshold drop people less confident than this
     * @param iouThreshold   non-maximum suppression: drop a box that overlaps a better one more than this
     * @return people sorted by score, best first
     */
    public static List<Person> parse(float[] out, int inputSize, float scoreThreshold, float iouThreshold) {
        if (out.length % CHANNELS != 0) {
            throw new IllegalArgumentException("Unrecognized pose output size " + out.length + " (expected " + CHANNELS + " x N)");
        }
        int n = out.length / CHANNELS;
        List<Person> candidates = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            float score = out[4 * n + i];
            if (score < scoreThreshold) continue;
            // The box and the points can use different scales; judge each by its own numbers.
            float boxScale = out[i] <= 2f && out[n + i] <= 2f && out[2 * n + i] <= 2f && out[3 * n + i] <= 2f ? inputSize : 1f;
            float cx = out[i] * boxScale, cy = out[n + i] * boxScale, w = out[2 * n + i] * boxScale, h = out[3 * n + i] * boxScale;
            Person p = new Person(score, cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
            float maxCoord = 0;
            for (int k = 0; k < KEYPOINTS; k++) {
                maxCoord = Math.max(maxCoord, Math.max(Math.abs(out[(5 + 3 * k) * n + i]), Math.abs(out[(6 + 3 * k) * n + i])));
            }
            float pointScale = maxCoord <= 2f ? inputSize : 1f;
            for (int k = 0; k < KEYPOINTS; k++) {
                p.kx[k] = out[(5 + 3 * k) * n + i] * pointScale;
                p.ky[k] = out[(6 + 3 * k) * n + i] * pointScale;
                p.kc[k] = out[(7 + 3 * k) * n + i];
            }
            candidates.add(p);
        }
        Collections.sort(candidates, (a, b) -> Float.compare(b.score, a.score));
        List<Person> kept = new ArrayList<>();
        for (Person c : candidates) {
            boolean overlaps = false;
            for (Person k : kept) {
                if (iou(k, c) > iouThreshold) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) kept.add(c);
        }
        return kept;
    }

    static float iou(Person a, Person b) {
        float ix = Math.max(0, Math.min(a.x2, b.x2) - Math.max(a.x1, b.x1));
        float iy = Math.max(0, Math.min(a.y2, b.y2) - Math.max(a.y1, b.y1));
        float inter = ix * iy;
        float union = a.area() + b.area() - inter;
        return union <= 0 ? 0 : inter / union;
    }
}
