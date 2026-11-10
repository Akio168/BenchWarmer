package com.benchwarmer.camera;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.util.Log;

import androidx.camera.core.ImageProxy;

import java.nio.ByteBuffer;

/**
 * Turns CameraX frames into Bitmaps (plain in-memory pictures), as cheaply as possible.
 *
 * The camera sensor is mounted sideways in the phone, so frames arrive as landscape 640×480
 * even when the phone is held upright; CameraX tells us how many degrees to rotate
 * (getRotationDegrees) to match what the user sees.
 *
 * Speed tricks:
 *  - Bitmaps are created once and reused every frame (no garbage → no stutter).
 *  - {@link #toRawBitmap} only copies the bytes; it does NOT rotate. YOLO folds the rotation
 *    into its resize step (one draw instead of two), and pose rotates its own copy with
 *    {@link #rotate} on the pose thread, in parallel with YOLO.
 *
 * IMPORTANT: returned Bitmaps are reused - overwritten by the next call. Don't keep them and
 * don't recycle() them. Each FrameConverter instance must be used from one thread only.
 */
public final class FrameConverter {

    private Bitmap raw;       // sideways, as the sensor delivers it
    private Bitmap upright;   // rotated to match the screen
    private Canvas uprightCanvas;
    private final Matrix rotationMatrix = new Matrix();
    private boolean loggedPath = false;

    /** Copies the camera frame into a reused Bitmap, still sideways (not rotated). */
    public Bitmap toRawBitmap(ImageProxy image) {
        ImageProxy.PlaneProxy plane = image.getPlanes()[0];
        int w = image.getWidth(), h = image.getHeight();
        // If the camera pads its rows (rowStride > width × 4 bytes), a direct copy would skew
        // the picture, so fall back to CameraX's own (slower, allocating) toBitmap().
        boolean fastPath = plane.getPixelStride() == 4 && plane.getRowStride() == w * 4;
        if (!loggedPath) {
            loggedPath = true;
            Log.i("Bench", "FrameConverter: " + w + "x" + h + " rowStride=" + plane.getRowStride()
                    + (fastPath ? " → fast copy" : " → toBitmap() fallback"));
        }
        if (!fastPath) {
            return image.toBitmap();
        }
        if (raw == null || raw.getWidth() != w || raw.getHeight() != h) {
            raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        }
        ByteBuffer buffer = plane.getBuffer();
        buffer.rewind();
        raw.copyPixelsFromBuffer(buffer);
        return raw;
    }

    /** Draws {@code source} rotated by {@code rotation} degrees into a reused upright Bitmap. */
    public Bitmap rotate(Bitmap source, int rotation) {
        if (rotation == 0) {
            return source;
        }
        int outW = uprightWidth(source.getWidth(), source.getHeight(), rotation);
        int outH = uprightHeight(source.getWidth(), source.getHeight(), rotation);
        if (upright == null || upright.getWidth() != outW || upright.getHeight() != outH) {
            upright = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            uprightCanvas = new Canvas(upright);
        }
        setUprightMatrix(rotationMatrix, rotation, source.getWidth(), source.getHeight());
        uprightCanvas.drawBitmap(source, rotationMatrix, null);
        return upright;
    }

    /**
     * Sets {@code m} to the transform that turns a sideways w×h image into its upright version.
     * Rotating around the top-left corner moves the picture to negative coordinates, so it's
     * shifted back into view afterwards.
     */
    public static void setUprightMatrix(Matrix m, int rotation, int w, int h) {
        m.setRotate(rotation);
        if (rotation == 90) m.postTranslate(h, 0);
        else if (rotation == 180) m.postTranslate(w, h);
        else if (rotation == 270) m.postTranslate(0, w);
    }

    public static int uprightWidth(int w, int h, int rotation) {
        return (rotation == 90 || rotation == 270) ? h : w;
    }

    public static int uprightHeight(int w, int h, int rotation) {
        return (rotation == 90 || rotation == 270) ? w : h;
    }
}
