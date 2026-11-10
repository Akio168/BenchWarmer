package com.benchwarmer.ml;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Turns the raw numbers that come out of a YOLO .tflite model into a list of {@link Detection}s.
 *
 * Ultralytics models come in two output layouts, and this class understands both:
 *
 * 1. "Raw" (YOLO11 and older): shape [1, 4 + numClasses, numAnchors].
 *    For every anchor (candidate box) there is cx, cy, w, h and one score per class.
 *    The data is stored channel by channel: all cx values, then all cy values, etc.
 *    Many candidates overlap the same object, so we must run NMS (see below) ourselves.
 *    At 320×320 input there are (320/8)² + (320/16)² + (320/32)² = 1600 + 400 + 100 = 2100 anchors.
 *
 * 2. "End-to-end" (YOLO26, NMS-free): shape [1, maxDetections, 6].
 *    Each row is already a final box: x1, y1, x2, y2, score, classId. No NMS needed.
 *
 * Coordinates may be normalized (0..1) or in input pixels (0..320); we detect which.
 *
 * Plain Java, no Android imports → tested in YoloOutputParserTest.
 */
public final class YoloOutputParser {

    private static final int[] STRIDES = {8, 16, 32};

    private YoloOutputParser() {
        // Only static methods; nobody should create an instance.
    }

    /** Number of candidate boxes a raw-layout YOLO model outputs for a square input. */
    public static int anchorCount(int inputSize) {
        int n = 0;
        for (int s : STRIDES) {
            int cells = inputSize / s;
            n += cells * cells;
        }
        return n;
    }

    /**
     * @param output         the model's output tensor, flattened
     * @param inputSize      model input size in pixels (e.g. 320)
     * @param labels         class names; index = classId
     * @param scoreThreshold drop detections less confident than this
     * @param iouThreshold   NMS: drop a box that overlaps a better box of the same class more than this
     * @param letterbox      maps model-input pixels back to camera-frame pixels
     */
    public static List<Detection> parse(float[] output, int inputSize, String[] labels,
                                        float scoreThreshold, float iouThreshold,
                                        Letterbox letterbox) {
        int anchors = anchorCount(inputSize);
        if (output.length % anchors == 0 && output.length / anchors > 4) {
            List<Detection> candidates = parseRaw(output, anchors, inputSize, labels, scoreThreshold, letterbox);
            return nonMaxSuppression(candidates, iouThreshold);
        }
        if (output.length % 6 == 0) {
            return parseEndToEnd(output, inputSize, labels, scoreThreshold, letterbox);
        }
        throw new IllegalArgumentException("Unrecognized YOLO output size " + output.length
                + " for input " + inputSize + " (expected (4+classes)×" + anchors + " or N×6)");
    }

    private static List<Detection> parseRaw(float[] out, int anchors, int inputSize, String[] labels,
                                            float scoreThreshold, Letterbox lb) {
        int numClasses = out.length / anchors - 4;
        // Ultralytics TFLite exports usually give 0..1 coordinates. Check the box centers to be sure.
        float coordScale = looksNormalized(out, 0, 2 * anchors) ? inputSize : 1f;

        List<Detection> result = new ArrayList<>();
        for (int i = 0; i < anchors; i++) {
            // Find the most likely class for this anchor.
            int bestClass = -1;
            float bestScore = scoreThreshold;
            for (int c = 0; c < numClasses; c++) {
                float s = out[(4 + c) * anchors + i];
                if (s > bestScore) {
                    bestScore = s;
                    bestClass = c;
                }
            }
            if (bestClass < 0) {
                continue; // nothing confident enough here (true for almost all anchors)
            }
            float cx = out[i] * coordScale;
            float cy = out[anchors + i] * coordScale;
            float w = out[2 * anchors + i] * coordScale;
            float h = out[3 * anchors + i] * coordScale;
            result.add(new Detection(bestClass, labelFor(labels, bestClass), bestScore,
                    lb.toSourceX(cx - w / 2), lb.toSourceY(cy - h / 2),
                    lb.toSourceX(cx + w / 2), lb.toSourceY(cy + h / 2)));
        }
        return result;
    }

    private static List<Detection> parseEndToEnd(float[] out, int inputSize, String[] labels,
                                                 float scoreThreshold, Letterbox lb) {
        int rows = out.length / 6;
        // Coordinates are columns 0..3 of each row; check whether they look normalized.
        float maxCoord = 0f;
        for (int r = 0; r < rows; r++) {
            if (out[r * 6 + 4] < scoreThreshold) continue;
            for (int k = 0; k < 4; k++) maxCoord = Math.max(maxCoord, Math.abs(out[r * 6 + k]));
        }
        float coordScale = maxCoord <= 2f ? inputSize : 1f;

        List<Detection> result = new ArrayList<>();
        for (int r = 0; r < rows; r++) {
            int o = r * 6;
            float score = out[o + 4];
            if (score < scoreThreshold) continue;
            int cls = Math.round(out[o + 5]);
            result.add(new Detection(cls, labelFor(labels, cls), score,
                    lb.toSourceX(out[o] * coordScale), lb.toSourceY(out[o + 1] * coordScale),
                    lb.toSourceX(out[o + 2] * coordScale), lb.toSourceY(out[o + 3] * coordScale)));
        }
        Collections.sort(result, (a, b) -> Float.compare(b.score, a.score));
        return result;
    }

    /**
     * Non-maximum suppression: when several boxes cover the same object, keep only the best one.
     * Sort by score; walk down the list keeping a box only if it doesn't overlap (IoU) an
     * already-kept box of the same class too much.
     */
    static List<Detection> nonMaxSuppression(List<Detection> boxes, float iouThreshold) {
        List<Detection> sorted = new ArrayList<>(boxes);
        Collections.sort(sorted, (a, b) -> Float.compare(b.score, a.score));
        List<Detection> kept = new ArrayList<>();
        for (Detection candidate : sorted) {
            boolean overlaps = false;
            for (Detection k : kept) {
                if (k.classId == candidate.classId && Detection.iou(k, candidate) > iouThreshold) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                kept.add(candidate);
            }
        }
        return kept;
    }

    private static boolean looksNormalized(float[] out, int from, int to) {
        float max = 0f;
        for (int i = from; i < to; i++) max = Math.max(max, Math.abs(out[i]));
        return max <= 2f;
    }

    private static String labelFor(String[] labels, int classId) {
        return (classId >= 0 && classId < labels.length) ? labels[classId] : ("class " + classId);
    }
}
