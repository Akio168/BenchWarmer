package com.benchwarmer.sim;

import java.util.Random;

/**
 * A pinhole camera on a tripod: turns 3D court points into pixels, like the phone does.
 *
 * Three placements (the same ones as the app's "Cam" button):
 *  - BEHIND:   on the court, behind the shooter and 30-50 degrees to the side of the basket's axis,
 *              7-11 m from the ring (the angle the rules were tuned on).
 *  - SIDELINE: on the sideline, 6.5-8.5 m to the side, looking across the court.
 *  - CENTER:   at half court on the centre line, 11.5-13 m from the ring, looking towards the shooter
 *              and the basket. Rendered at 1280 px wide (the app's "Res 1280"); the others at 640.
 *
 * The camera is aimed so the ring appears in the upper part of the picture, like the real sessions.
 */
public final class CameraModel {

    public enum Placement {
        BEHIND("behind"), SIDELINE("sideline"), CENTER("center");

        private final String tag;

        Placement(String tag) {
            this.tag = tag;
        }

        public String tag() {
            return tag;
        }
    }

    final Placement placement;
    final V3 pos;
    final double focalPx;
    public final int width, height;
    private V3 fwd, right, up;

    private CameraModel(Placement placement, V3 pos, double focalPx, int width, int height) {
        this.placement = placement;
        this.pos = pos;
        this.focalPx = focalPx;
        this.width = width;
        this.height = height;
    }

    static CameraModel random(Placement p, Random rnd) {
        int w = p == Placement.CENTER ? 1280 : 640;
        int h = w * 3 / 4;
        double hfov = Math.toRadians(60 + 12 * rnd.nextDouble());
        double focal = (w / 2.0) / Math.tan(hfov / 2);
        double camZ = 1.0 + 0.8 * rnd.nextDouble() - Court.RIM_HEIGHT;         // tripod height 1.0-1.8 m
        double side = rnd.nextBoolean() ? 1 : -1;
        V3 pos;
        switch (p) {
            case BEHIND: {
                double az = Math.toRadians(30 + 20 * rnd.nextDouble());
                double d = 7 + 4 * rnd.nextDouble();
                pos = new V3(side * d * Math.sin(az), d * Math.cos(az), camZ);
                break;
            }
            case SIDELINE:
                pos = new V3(side * (6.5 + 2 * rnd.nextDouble()), 2 + 3 * rnd.nextDouble(), camZ);
                break;
            default:
                pos = new V3(-1 + 2 * rnd.nextDouble(), 11.5 + 1.5 * rnd.nextDouble(), camZ);
        }
        CameraModel cam = new CameraModel(p, pos, focal, w, h);

        // Aim: put the ring at a chosen pixel (centre-ish, upper part), with a little roll.
        double wantU = w * (0.35 + 0.30 * rnd.nextDouble());
        double wantV = h * (0.12 + 0.25 * rnd.nextDouble());
        double roll = Math.toRadians(0.5) * rnd.nextGaussian();
        V3 toRim = new V3(-pos.x, -pos.y, -pos.z);
        double yaw = Math.atan2(toRim.x, toRim.y);
        double pitch = Math.atan2(toRim.z, toRim.horizontal());
        for (int i = 0; i < 8; i++) {
            cam.setOrientation(yaw, pitch, roll);
            double[] q = cam.project(new V3(0, 0, 0));
            yaw += (q[0] - wantU) / focal;           // ring too far right → turn the camera right
            pitch += (wantV - q[1]) / focal;         // ring too high → tilt the camera up
        }
        cam.setOrientation(yaw, pitch, roll);
        return cam;
    }

    private void setOrientation(double yaw, double pitch, double roll) {
        V3 f = new V3(Math.cos(pitch) * Math.sin(yaw), Math.cos(pitch) * Math.cos(yaw), Math.sin(pitch));
        V3 r = new V3(f.y, -f.x, 0).unit();
        V3 u = r.cross(f);
        fwd = f;
        right = r.mul(Math.cos(roll)).add(u.mul(Math.sin(roll)));
        up = r.mul(-Math.sin(roll)).add(u.mul(Math.cos(roll)));
    }

    /** Pixel position {u, v, depth in metres} of a world point, or null if it is behind the camera. */
    double[] project(V3 world) {
        V3 d = world.sub(pos);
        double zc = d.dot(fwd);
        if (zc < 0.3) return null;
        return new double[]{width / 2.0 + focalPx * d.dot(right) / zc, height / 2.0 - focalPx * d.dot(up) / zc, zc};
    }

    /** Diameter in pixels of the ball at the given distance from the camera. */
    double ballDiameterPx(double depth) {
        return focalPx * 2 * Court.BALL_R / depth;
    }

    /**
     * The "rim" box the detector draws: ring AND net together (that is how the training pictures are
     * labelled), as {left, top, right, bottom} in pixels. Because the net hangs below the ring, the ring
     * sits in the TOP part of this box.
     */
    double[] rimBox() {
        double l = 1e9, t = 1e9, r = -1e9, b = -1e9;
        for (int k = 0; k < 24; k++) {
            double a = 2 * Math.PI * k / 24;
            V3[] pts = {
                    new V3((Court.RING_R + Court.TUBE_R) * Math.cos(a), (Court.RING_R + Court.TUBE_R) * Math.sin(a), 0),
                    new V3(Court.NET_BOTTOM_R * Math.cos(a), Court.NET_BOTTOM_R * Math.sin(a), -Court.NET_LENGTH)};
            for (V3 p : pts) {
                double[] q = project(p);
                if (q == null) continue;
                l = Math.min(l, q[0]);
                r = Math.max(r, q[0]);
                t = Math.min(t, q[1]);
                b = Math.max(b, q[1]);
            }
        }
        return new double[]{l, t, r, b};
    }

    /**
     * The box a person standing at (feet.x, feet.y) occupies in the picture, {left, top, right, bottom}, or null
     * if they are behind the camera. A person is 1.85 m tall and 0.65 m wide (arms included).
     */
    double[] personBox(V3 feet) {
        double[] bottom = project(new V3(feet.x, feet.y, Court.FLOOR));
        double[] top = project(new V3(feet.x, feet.y, 1.85 - Court.RIM_HEIGHT));
        if (bottom == null || top == null) return null;
        double half = focalPx * 0.65 / bottom[2] / 2;
        double u = (bottom[0] + top[0]) / 2;
        return new double[]{u - half, top[1], u + half, bottom[1]};
    }

    /** Pixel width of the ring alone (outer edge to outer edge). */
    double ringWidthPx() {
        double[] a = project(new V3(-(Court.RING_R + Court.TUBE_R), 0, 0));
        double[] b = project(new V3(Court.RING_R + Court.TUBE_R, 0, 0));
        double[] c = project(new V3(0, -(Court.RING_R + Court.TUBE_R), 0));
        double[] d = project(new V3(0, Court.RING_R + Court.TUBE_R, 0));
        return Math.max(Math.hypot(a[0] - b[0], a[1] - b[1]), Math.hypot(c[0] - d[0], c[1] - d[1]));
    }
}
