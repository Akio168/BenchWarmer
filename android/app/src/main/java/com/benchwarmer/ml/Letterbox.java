package com.benchwarmer.ml;

/**
 * The math for "letterboxing": shrinking a camera frame (e.g. 480×640) into the square model
 * input (e.g. 320×320) WITHOUT stretching it. The image is scaled to fit and the leftover space
 * is filled with padding bars, like a widescreen movie on an old TV.
 *
 *     scale = 320 / 640 = 0.5   →  480×640 becomes 240×320
 *     padX  = (320 - 240) / 2 = 40 px of padding on the left and right
 *
 * The detector returns boxes in model-input pixels; toSourceX/Y undo the scale and padding
 * to get back to camera-frame pixels.
 */
public final class Letterbox {

    public final int sourceWidth, sourceHeight, targetSize;
    public final float scale;
    public final float padX, padY;

    public Letterbox(int sourceWidth, int sourceHeight, int targetSize) {
        this.sourceWidth = sourceWidth;
        this.sourceHeight = sourceHeight;
        this.targetSize = targetSize;
        this.scale = Math.min(targetSize / (float) sourceWidth, targetSize / (float) sourceHeight);
        this.padX = (targetSize - sourceWidth * scale) / 2f;
        this.padY = (targetSize - sourceHeight * scale) / 2f;
    }

    /** Model-input x (0..targetSize) → camera-frame x, clamped to the frame. */
    public float toSourceX(float modelX) {
        return clamp((modelX - padX) / scale, sourceWidth);
    }

    /** Model-input y (0..targetSize) → camera-frame y, clamped to the frame. */
    public float toSourceY(float modelY) {
        return clamp((modelY - padY) / scale, sourceHeight);
    }

    private static float clamp(float v, int max) {
        return Math.max(0f, Math.min(v, max));
    }
}
