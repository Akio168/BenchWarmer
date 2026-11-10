package com.benchwarmer.ml;

/**
 * Packs image pixels into the float array a model expects as input.
 *
 * Android gives pixels as ints (0xAARRGGBB). Models want separate R, G, B floats in 0..1,
 * in one of two orders ("layouts"):
 *
 *   NCHW (channels first), shape [1, 3, H, W]: all red values, then all green, then all blue.
 *        → what current Ultralytics LiteRT exports use (our yolo11n/yolo26n files).
 *   NHWC (channels last),  shape [1, H, W, 3]: R,G,B of pixel 0, then R,G,B of pixel 1, ...
 *        → what older TensorFlow-based exports used.
 *
 * Feeding the wrong layout doesn't crash (the array has the same length) - the model just
 * sees a scrambled picture and detects nothing. Hence the unit test.
 *
 * Plain Java, no Android imports.
 */
public final class ImageTensor {

    private ImageTensor() {
    }

    /**
     * @param pixels        ARGB pixels, row by row (length = width × height)
     * @param out           destination, length = 3 × pixels.length
     * @param channelsFirst true for NCHW, false for NHWC
     */
    public static void pack(int[] pixels, float[] out, boolean channelsFirst) {
        int n = pixels.length;
        if (out.length != 3 * n) {
            throw new IllegalArgumentException("out must have length 3 × pixels");
        }
        final float inv = 1f / 255f;
        if (channelsFirst) {
            for (int i = 0; i < n; i++) {
                int p = pixels[i];
                out[i] = ((p >> 16) & 0xFF) * inv;          // red plane
                out[n + i] = ((p >> 8) & 0xFF) * inv;       // green plane
                out[2 * n + i] = (p & 0xFF) * inv;          // blue plane
            }
        } else {
            for (int i = 0, j = 0; i < n; i++) {
                int p = pixels[i];
                out[j++] = ((p >> 16) & 0xFF) * inv;
                out[j++] = ((p >> 8) & 0xFF) * inv;
                out[j++] = (p & 0xFF) * inv;
            }
        }
    }
}
