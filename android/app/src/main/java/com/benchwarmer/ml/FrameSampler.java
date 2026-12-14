package com.benchwarmer.ml;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;

import com.benchwarmer.camera.FrameConverter;

/**
 * Makes a SMALL, upright copy of a camera frame (160 px wide) as an int[] of ARGB pixels, for cheap colour analysis
 * (see {@link com.benchwarmer.dribble.ColorBallFinder}). All objects are reused, so a frame costs no allocation: only a small
 * draw (the GPU/CPU scales the picture down) and a copy of 19,200 ints.
 *
 * Android class (uses Bitmap/Canvas); the colour logic itself is plain Java. Use it from the analysis thread only.
 */
public final class FrameSampler {

    private final int width;
    private Bitmap small;
    private Canvas canvas;
    private int[] pixels = new int[0];
    private final Matrix matrix = new Matrix();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private int smallW, smallH;
    private double scale = 1.0;                      // small-picture pixels per upright frame pixel

    public FrameSampler(int width) {
        this.width = width;
    }

    /** Draws {@code frame} (turned upright by {@code rotation}) into the small bitmap and returns its pixels. */
    public int[] grab(Bitmap frame, int rotation) {
        int uw = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
        int uh = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);
        int sw = width, sh = Math.max(1, Math.round(uh * (float) width / uw));
        if (small == null || sw != smallW || sh != smallH) {
            smallW = sw;
            smallH = sh;
            small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            canvas = new Canvas(small);
            pixels = new int[sw * sh];
        }
        scale = sw / (double) uw;
        FrameConverter.setUprightMatrix(matrix, rotation, frame.getWidth(), frame.getHeight());
        matrix.postScale((float) scale, (float) scale);
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(frame, matrix, paint);
        small.getPixels(pixels, 0, sw, 0, 0, sw, sh);
        return pixels;
    }

    public int width() {
        return smallW;
    }

    public int height() {
        return smallH;
    }

    /** Small-picture pixels per upright-frame pixel (multiply frame coordinates by it, divide small ones by it). */
    public double scale() {
        return scale;
    }
}
