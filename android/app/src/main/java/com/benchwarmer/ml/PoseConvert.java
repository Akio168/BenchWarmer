package com.benchwarmer.ml;

/**
 * Turns a person found by the pose model on a CROP of the camera picture into a {@link PoseResult} (33 MediaPipe-style slots,
 * normalized to the whole upright picture), so the skeleton smoother and the drawing code that already exist can use it.
 *
 * The crop was letterboxed into the model's square input (same math as the detector's {@link Letterbox}); this undoes
 * that: model pixel → crop pixel → picture pixel → 0..1. Slots the 17-point model doesn't have get visibility 0.
 * Plain Java → tested in PoseConvertTest.
 */
public final class PoseConvert {

    private PoseConvert() {
    }

    /**
     * @param p       the person, in model-input pixels
     * @param inputSize model input size
     * @param cropX, cropY, cropW, cropH  the crop in UPRIGHT picture pixels
     * @param frameW, frameH              the upright picture size
     */
    public static PoseResult toPoseResult(PoseYoloParser.Person p, int inputSize, double cropX, double cropY, double cropW,
                                          double cropH, int frameW, int frameH) {
        Letterbox lb = new Letterbox((int) Math.round(cropW), (int) Math.round(cropH), inputSize);
        PoseResult r = new PoseResult();
        for (int k = 0; k < PoseYoloParser.KEYPOINTS; k++) {
            int slot = PoseYoloParser.COCO_TO_MEDIAPIPE[k];
            double px = cropX + (p.kx[k] - lb.padX) / lb.scale;
            double py = cropY + (p.ky[k] - lb.padY) / lb.scale;
            r.x[slot] = (float) Math.max(0, Math.min(1, px / frameW));
            r.y[slot] = (float) Math.max(0, Math.min(1, py / frameH));
            r.visibility[slot] = Math.max(0f, Math.min(1f, p.kc[k]));
        }
        return r;
    }

    /** The person's box in upright picture pixels: {x1, y1, x2, y2}. */
    public static double[] boxInPicture(PoseYoloParser.Person p, int inputSize, double cropX, double cropY, double cropW, double cropH) {
        Letterbox lb = new Letterbox((int) Math.round(cropW), (int) Math.round(cropH), inputSize);
        return new double[]{cropX + (p.x1 - lb.padX) / lb.scale, cropY + (p.y1 - lb.padY) / lb.scale,
                cropX + (p.x2 - lb.padX) / lb.scale, cropY + (p.y2 - lb.padY) / lb.scale};
    }
}
