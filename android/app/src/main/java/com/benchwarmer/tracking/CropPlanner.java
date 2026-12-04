package com.benchwarmer.tracking;

import com.benchwarmer.ml.Detection;

/**
 * Decides which part of the picture to give to the pose model: a rectangle around the shooter.
 *
 * Why: the pose model first looks for a person in the whole picture shrunk to about 224 pixels, so a
 * player far from the camera becomes a few pixels and is missed. On a crop around the player they fill the
 * picture and are found easily. The crop has a fixed shape (width:height = 3:4, good for a standing person),
 * is clamped to the frame, and doesn't move or resize for small changes (hysteresis), so the pose model
 * sees a steady picture instead of a jittering one.
 *
 * Plain Java, no Android.
 */
public final class CropPlanner {

    /** A crop rectangle in frame pixels. */
    public static final class Crop {
        public final int x, y, w, h;

        Crop(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        @Override
        public String toString() {
            return "crop(" + x + "," + y + " " + w + "x" + h + ")";
        }
    }

    public static final class Config {
        /** Space added around the person's box (fractions of its width / height, each side). */
        public double marginX = 0.30, marginY = 0.15;
        /** Crop width / height. */
        public double aspect = 0.75;
        /** Smallest crop height, in pixels. */
        public int minHeight = 96;
        /** The old crop is kept while the person's box is inside it with this margin (fraction of the crop) ... */
        public double keepMargin = 0.04;
        /** ... and the ideal crop size differs from it by less than this fraction. */
        public double maxSizeChange = 0.25;
    }

    private final Config cfg;
    private Crop previous;

    public CropPlanner() {
        this(new Config());
    }

    public CropPlanner(Config cfg) {
        this.cfg = cfg;
    }

    /** @return the crop to use for this person box in a frame of the given size */
    public Crop plan(Detection box, int frameW, int frameH) {
        double cw = Math.max(box.width() * (1 + 2 * cfg.marginX), box.height() * (1 + 2 * cfg.marginY) * cfg.aspect);
        double ch = cw / cfg.aspect;
        ch = Math.max(ch, cfg.minHeight);
        ch = Math.min(ch, frameH);
        cw = ch * cfg.aspect;
        if (cw > frameW) {                              // a very wide frame is not the problem; a narrow one is
            cw = frameW;
            ch = cw / cfg.aspect;
        }

        if (previous != null) {
            double mx = cfg.keepMargin * previous.w, my = cfg.keepMargin * previous.h;
            boolean inside = box.left >= previous.x + mx && box.right <= previous.x + previous.w - mx
                    && box.top >= previous.y + my && box.bottom <= previous.y + previous.h - my;
            boolean similarSize = Math.abs(ch - previous.h) / previous.h <= cfg.maxSizeChange;
            if (inside && similarSize) return previous;
        }

        double cx = (box.left + box.right) / 2.0, cy = (box.top + box.bottom) / 2.0;
        int w = (int) Math.round(cw), h = (int) Math.round(ch);
        int x = (int) Math.round(cx - cw / 2), y = (int) Math.round(cy - ch / 2);
        x = Math.max(0, Math.min(frameW - w, x));
        y = Math.max(0, Math.min(frameH - h, y));
        previous = new Crop(x, y, w, h);
        return previous;
    }

    public void reset() {
        previous = null;
    }
}
