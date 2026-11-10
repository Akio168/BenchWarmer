package com.benchwarmer.ml;

/**
 * One object found by the detector: a class, a confidence score and a box.
 *
 * Box coordinates are in pixels of the (upright) camera frame, not of the 320×320 model input.
 * Plain Java (no Android imports) so it can be used in unit tests.
 *
 * "final" fields can only be set once, in the constructor. That makes the object immutable,
 * which is safe to hand from the background thread to the UI thread.
 */
public final class Detection {

    public final int classId;
    public final String label;
    public final float score;
    public final float left, top, right, bottom;

    public Detection(int classId, String label, float score,
                     float left, float top, float right, float bottom) {
        this.classId = classId;
        this.label = label;
        this.score = score;
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
    }

    public float width() {
        return right - left;
    }

    public float height() {
        return bottom - top;
    }

    /** Intersection-over-union: how much two boxes overlap, from 0 (not at all) to 1 (identical). */
    public static float iou(Detection a, Detection b) {
        float interW = Math.min(a.right, b.right) - Math.max(a.left, b.left);
        float interH = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        if (interW <= 0 || interH <= 0) {
            return 0f;
        }
        float inter = interW * interH;
        float union = a.width() * a.height() + b.width() * b.height() - inter;
        return union <= 0 ? 0f : inter / union;
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "%s %.2f [%.0f,%.0f,%.0f,%.0f]",
                label, score, left, top, right, bottom);
    }
}
