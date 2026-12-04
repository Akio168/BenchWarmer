package com.benchwarmer.sim;

import java.util.Random;

/**
 * Draws random shots the way a recreational player would take them: from different spots, with
 * different arcs, mostly straight at the ring, sometimes off the backboard, and with throwing
 * errors that grow with the distance. The errors decide how often the shot misses.
 */
final class ShotSampler {
    private ShotSampler() {
    }

    /** One planned shot. */
    static final class Shot {
        final V3 shooter;       // where the shooter stands (x, y on the floor; z = 0 unused)
        final V3 release;       // where the ball leaves the hands
        final V3 velocity;      // its launch velocity
        final String kind;      // "direct", "bank" or "close"
        final double distance;  // shooter to ring, metres

        Shot(V3 shooter, V3 release, V3 velocity, String kind, double distance) {
            this.shooter = shooter;
            this.release = release;
            this.velocity = velocity;
            this.kind = kind;
            this.distance = distance;
        }
    }

    /** Overall size of the throwing errors (see the comment where it is used). */
    static final double ERROR_SCALE = 0.35;

    /**
     * A bank shot loses energy at the board, so the ball must be thrown a bit harder than the "mirror
     * image" aim needs. Players learn this by feel; we find the factor by trying: the middle of the range
     * of speeds that go in when the board is average-bouncy (restitution 0.65).
     */
    static double bankSpeedFactor(V3 release, V3 dir, double angle, double speed) {
        Random average = new Random() {
            @Override
            public double nextDouble() {
                return 0.5;                                   // always the average bounciness
            }
        };
        double first = -1, last = -1;
        for (int i = 0; i <= 40; i++) {
            double factor = 1.0 + 0.005 * i;
            double v = speed * factor;
            V3 vel = new V3(v * Math.cos(angle) * dir.x, v * Math.cos(angle) * dir.y, v * Math.sin(angle));
            if (ShotPhysics.simulate(release, vel, average).made) {
                if (first < 0) first = factor;
                last = factor;
            }
        }
        return first < 0 ? 1.04 : (first + last) / 2;
    }

    /**
     * @param skill multiplies all throwing errors: 1 = average club player, 0.6 = good, 1.8 = beginner
     */
    static Shot sample(Random rnd, double skill) {
        // Where from: 25% close (layups), 55% mid-range, 20% long.
        double u = rnd.nextDouble();
        double dist = u < 0.25 ? 1.2 + 1.8 * rnd.nextDouble()
                : u < 0.80 ? 3.0 + 3.75 * rnd.nextDouble()
                : 6.75 + 1.75 * rnd.nextDouble();
        double phi = Math.toRadians(-75 + 150 * rnd.nextDouble());          // 0 = straight in front of the basket
        V3 shooter = new V3(dist * Math.sin(phi), dist * Math.cos(phi), 0);
        V3 toRim = new V3(-shooter.x, -shooter.y, 0).unit();

        String kind = dist < 3.0 ? "close" : "direct";
        double absPhi = Math.abs(Math.toDegrees(phi));
        if (dist >= 2.0 && dist <= 6.0 && absPhi >= 20 && absPhi <= 65 && rnd.nextDouble() < 0.10) kind = "bank";

        // Release point: a little in front of the body, above the head.
        double zAbs = (dist < 3.0 ? 2.2 + 0.4 * rnd.nextDouble() : 1.95 + 0.55 * rnd.nextDouble());
        V3 release = new V3(shooter.x + 0.25 * toRim.x, shooter.y + 0.25 * toRim.y, zAbs - Court.RIM_HEIGHT);

        // Aim point: the ring centre, or (for a bank shot) the ring's mirror image behind the board.
        double tx = 0, ty = kind.equals("bank") ? 2 * Court.BOARD_Y : 0, tz = 0;
        double dh = Math.hypot(tx - release.x, ty - release.y);
        V3 dir = new V3(tx - release.x, ty - release.y, 0).unit();
        double angle = Math.toRadians(44 + 16 * rnd.nextDouble());
        double v = ShotPhysics.idealSpeed(release.z, tz, dh, angle);
        if (kind.equals("bank")) v *= bankSpeedFactor(release, dir, angle, v);

        // Throwing errors (the wild 4% are three times as bad). ERROR_SCALE was tuned so that an
        // average player (skill 1) makes roughly 55-60% of these shots (the 2026-11-30 session: ~79%
        // for a shooter taking mostly easy shots).
        double wild = rnd.nextDouble() < 0.04 ? 3 : 1;
        double sv = ERROR_SCALE * (0.010 + 0.0035 * dist) * skill * wild;                 // speed error (relative)
        double saz = Math.toRadians(ERROR_SCALE * (0.35 + 0.12 * dist)) * skill * wild;   // left/right aiming error
        double sel = Math.toRadians(ERROR_SCALE * 0.5) * skill * wild;                    // up/down aiming error
        v *= 1 + sv * rnd.nextGaussian();
        double az = saz * rnd.nextGaussian();
        angle += sel * rnd.nextGaussian();
        double cosA = Math.cos(angle), sinA = Math.sin(angle);
        double dx = dir.x * Math.cos(az) - dir.y * Math.sin(az);
        double dy = dir.x * Math.sin(az) + dir.y * Math.cos(az);
        V3 velocity = new V3(v * cosA * dx, v * cosA * dy, v * sinA);
        return new Shot(shooter, release, velocity, kind, dist);
    }
}
