package com.benchwarmer.tracking;

/**
 * The tracker's estimate of the ball at one moment.
 *
 * x, y: ball centre in frame pixels (y grows DOWNWARD, as in all images).
 * vx, vy: velocity in pixels/second (vy < 0 means the ball is going UP).
 * measured: true if the detector actually saw the ball this frame; false if the position is
 *           only the tracker's prediction (the detector missed it).
 * hits: in how many frames the detector has seen the ball in this track so far (1 = just started).
 *       A ball seen in a single frame is often a false detection.
 */
public final class TrackPoint {

    public final double t;          // seconds
    public final double x, y;
    public final double vx, vy;
    public final double size;       // ball diameter estimate in pixels
    public final boolean measured;
    public final int hits;

    public TrackPoint(double t, double x, double y, double vx, double vy, double size, boolean measured) {
        this(t, x, y, vx, vy, size, measured, 1);
    }

    public TrackPoint(double t, double x, double y, double vx, double vy, double size, boolean measured, int hits) {
        this.hits = hits;
        this.t = t;
        this.x = x;
        this.y = y;
        this.vx = vx;
        this.vy = vy;
        this.size = size;
        this.measured = measured;
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "t=%.3f (%.0f,%.0f) v=(%.0f,%.0f)%s",
                t, x, y, vx, vy, measured ? "" : " predicted");
    }
}
