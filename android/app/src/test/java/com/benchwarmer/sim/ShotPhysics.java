package com.benchwarmer.sim;

import java.util.Random;

/**
 * Flight of a basketball in 3D: gravity, air drag, bounces off the ring and the backboard, and a net
 * that slows the ball down. The ball is a sphere; the ring is a circle of steel tube.
 *
 * "Made" = the ball's centre goes DOWN through the disc of the ring. Everything else (hits the
 * rim and drops in, rolls out, bounces off the board, airball) follows from the physics.
 *
 * Simplifications (honest list, see docs/simulator.md): no spin, no friction on bounces beyond a
 * random bounciness, the ring is rigid, the net is a drag zone, no stanchion or other obstacles.
 */
final class ShotPhysics {
    private ShotPhysics() {
    }

    static final double DT = 0.001;       // physics step: 1 ms
    private static final int MAX_STEPS = 6000;

    /** The path of one shot, sampled every millisecond, plus what happened. */
    static final class Flight {
        final double[] x = new double[MAX_STEPS + 1], y = new double[MAX_STEPS + 1], z = new double[MAX_STEPS + 1];
        int n;
        boolean made, hitRim, hitBoard;
        double madeTime = Double.NaN;          // seconds after release when the ball crossed the ring going down

        double duration() {
            return (n - 1) * DT;
        }

        /** Ball centre {@code tau} seconds after release, or null when the flight is over (or tau < 0). */
        V3 at(double tau) {
            if (n < 2 || tau < 0 || tau > duration()) return null;
            double f = tau / DT;
            int i = Math.min((int) f, n - 2);
            double a = f - i;
            return new V3(x[i] + a * (x[i + 1] - x[i]), y[i] + a * (y[i + 1] - y[i]), z[i] + a * (z[i + 1] - z[i]));
        }
    }

    static Flight simulate(V3 release, V3 velocity, Random rnd) {
        Flight fl = new Flight();
        double px = release.x, py = release.y, pz = release.z;
        double vx = velocity.x, vy = velocity.y, vz = velocity.z;
        fl.x[0] = px;
        fl.y[0] = py;
        fl.z[0] = pz;
        fl.n = 1;
        for (int step = 1; step <= MAX_STEPS; step++) {
            double prevZ = pz, prevX = px, prevY = py;

            // Forces: gravity + air drag (+ the net while the ball is inside it).
            double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);
            double ax = -Court.DRAG * speed * vx;
            double ay = -Court.DRAG * speed * vy;
            double az = -Court.G - Court.DRAG * speed * vz;
            double hd = Math.hypot(px, py);
            if (pz < 0 && pz > -Court.NET_LENGTH && hd < Court.RING_R + 0.03) {
                ax += -6.0 * vx - 40.0 * px;          // the net slows the ball and pulls it to the middle
                ay += -6.0 * vy - 40.0 * py;
                az += -3.0 * vz;
            }
            vx += ax * DT;
            vy += ay * DT;
            vz += az * DT;
            px += vx * DT;
            py += vy * DT;
            pz += vz * DT;

            // Ring: the ball bounces off the closest point of the steel tube.
            hd = Math.hypot(px, py);
            if (hd > 1e-9) {
                double cx = Court.RING_R * px / hd, cy = Court.RING_R * py / hd;      // closest point on the ring (z = 0)
                double dx = px - cx, dy = py - cy, dz = pz;
                double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                double minDist = Court.BALL_R + Court.TUBE_R;
                if (dist < minDist && dist > 1e-9) {
                    double nx = dx / dist, ny = dy / dist, nz = dz / dist;
                    double vn = vx * nx + vy * ny + vz * nz;
                    if (vn < 0) {
                        double e = 0.40 + 0.25 * rnd.nextDouble();                  // random bounciness
                        vx -= (1 + e) * vn * nx;
                        vy -= (1 + e) * vn * ny;
                        vz -= (1 + e) * vn * nz;
                    }
                    px = cx + nx * minDist;
                    py = cy + ny * minDist;
                    pz = nz * minDist;
                    fl.hitRim = true;
                }
            }

            // Backboard: a flat rectangle behind the ring.
            if (vy < 0 && py - Court.BALL_R < Court.BOARD_Y && py > Court.BOARD_Y - 0.25
                    && Math.abs(px) < Court.BOARD_HALF_WIDTH
                    && pz > Court.BOARD_BOTTOM - Court.BALL_R && pz < Court.BOARD_TOP + Court.BALL_R) {
                double e = 0.55 + 0.20 * rnd.nextDouble();
                vy = -e * vy;
                vx *= 0.92;
                vz *= 0.92;
                py = Court.BOARD_Y + Court.BALL_R;
                fl.hitBoard = true;
            }

            // Made: the centre crosses the ring plane downwards inside the ring's opening.
            if (!fl.made && prevZ >= 0 && pz < 0 && vz < 0) {
                double f = prevZ / (prevZ - pz);
                double cx = prevX + f * (px - prevX), cy = prevY + f * (py - prevY);
                if (Math.hypot(cx, cy) < Court.RING_INNER_R) {
                    fl.made = true;
                    fl.madeTime = (step - 1 + f) * DT;
                }
            }

            fl.x[step] = px;
            fl.y[step] = py;
            fl.z[step] = pz;
            fl.n = step + 1;
            if (pz < Court.FLOOR + Court.BALL_R || py < -4 || Math.abs(px) > 15) break;
        }
        return fl;
    }

    /**
     * The launch speed that makes a drag-affected ball, thrown at {@code angle} (radians above the
     * horizontal) from height {@code z0}, arrive at height {@code zTarget} after travelling
     * {@code distance} metres horizontally. Found by bisection on a light 2D model (no bounces).
     */
    static double idealSpeed(double z0, double zTarget, double distance, double angle) {
        double lo = 3, hi = 25;
        for (int i = 0; i < 40; i++) {
            double mid = (lo + hi) / 2;
            // Too slow = the ball is already lower than the target when it gets there.
            if (heightAtDistance(mid, angle, z0, distance) < zTarget) lo = mid;
            else hi = mid;
        }
        return (lo + hi) / 2;
    }

    /** Height of the ball once it has travelled {@code distance} horizontally (2D flight with drag). */
    private static double heightAtDistance(double speed, double angle, double z0, double distance) {
        double s = 0, z = z0, vs = speed * Math.cos(angle), vz = speed * Math.sin(angle);
        for (int i = 0; i < MAX_STEPS && s < distance; i++) {
            double v = Math.hypot(vs, vz);
            vs += -Court.DRAG * v * vs * DT;
            vz += (-Court.G - Court.DRAG * v * vz) * DT;
            s += vs * DT;
            z += vz * DT;
            if (z < Court.FLOOR) return Court.FLOOR;
        }
        return z;
    }
}
