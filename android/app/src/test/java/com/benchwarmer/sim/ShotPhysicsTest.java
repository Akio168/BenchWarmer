package com.benchwarmer.sim;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

/** Does the simulated physics behave like a basketball? (Loose checks: the point is the right behaviour, not exact numbers.) */
public class ShotPhysicsTest {

    /** A shot from free-throw distance with a perfect speed, aimed straight at the ring centre. */
    private static V3[] freeThrow(double speedFactor) {
        V3 release = new V3(0, 4.6, 2.1 - Court.RIM_HEIGHT);
        double angle = Math.toRadians(52);
        double v = ShotPhysics.idealSpeed(release.z, 0, release.horizontal(), angle) * speedFactor;
        V3 vel = new V3(0, -v * Math.cos(angle), v * Math.sin(angle));      // towards the basket (-y)
        return new V3[]{release, vel};
    }

    @Test
    public void aPerfectShotGoesInWithoutTouchingTheRim() {
        V3[] s = freeThrow(1.0);
        ShotPhysics.Flight f = ShotPhysics.simulate(s[0], s[1], new Random(1));
        assertTrue("should be made", f.made);
        assertFalse("a clean swish should not touch the rim", f.hitRim);
        assertFalse(f.hitBoard);
        assertTrue(f.madeTime > 0.5 && f.madeTime < 2.0);
    }

    @Test
    public void tooWeakMissesShort_tooStrongMissesLong() {
        assertFalse(ShotPhysics.simulate(freeThrow(0.93)[0], freeThrow(0.93)[1], new Random(1)).made);
        assertFalse(ShotPhysics.simulate(freeThrow(1.10)[0], freeThrow(1.10)[1], new Random(1)).made);
    }

    @Test
    public void aBallThrownFarToTheSideMisses() {
        V3[] s = freeThrow(1.0);
        V3 sideways = new V3(s[1].x + 1.2, s[1].y, s[1].z);
        assertFalse(ShotPhysics.simulate(s[0], sideways, new Random(1)).made);
    }

    @Test
    public void bankShotsOffTheBoardOftenGoIn() {
        // From 45 degrees, aimed at the mirror image of the ring behind the board, with the sampler's
        // speed correction for the energy lost at the board and a small throwing error.
        int made = 0, board = 0, n = 200;
        Random rnd = new Random(5);
        for (int i = 0; i < n; i++) {
            V3 release = new V3(2.6, 2.6, 2.1 - Court.RIM_HEIGHT);
            V3 target = new V3(0, 2 * Court.BOARD_Y, 0);
            double dh = Math.hypot(target.x - release.x, target.y - release.y);
            double angle = Math.toRadians(50);
            V3 dir = new V3(target.x - release.x, target.y - release.y, 0).unit();
            double v0 = ShotPhysics.idealSpeed(release.z, 0, dh, angle);
            double v = v0 * ShotSampler.bankSpeedFactor(release, dir, angle, v0) * (1 + 0.004 * rnd.nextGaussian());
            V3 vel = new V3(v * Math.cos(angle) * dir.x, v * Math.cos(angle) * dir.y, v * Math.sin(angle));
            ShotPhysics.Flight f = ShotPhysics.simulate(release, vel, rnd);
            if (f.made) made++;
            if (f.hitBoard) board++;
        }
        assertTrue("most of these should hit the board: " + board, board > n * 0.8);
        assertTrue("a good share should go in: " + made + "/" + n, made > n * 0.4);
    }

    @Test
    public void theNetSlowsTheBallDown() {
        V3[] s = freeThrow(1.0);
        ShotPhysics.Flight f = ShotPhysics.simulate(s[0], s[1], new Random(1));
        // Speed (m/s) just before the ring vs just below the net.
        double t = f.madeTime;
        V3 a = f.at(t - 0.05), b = f.at(t), c = f.at(t + 0.10);
        double vBefore = b.sub(a).norm() / 0.05, vAfter = c.sub(b).norm() / 0.10;
        assertTrue("before " + vBefore + " after " + vAfter, vAfter < vBefore);
    }

    @Test
    public void sameSeedSameFlight() {
        V3[] s = freeThrow(0.99);
        ShotPhysics.Flight a = ShotPhysics.simulate(s[0], s[1], new Random(42));
        ShotPhysics.Flight b = ShotPhysics.simulate(s[0], s[1], new Random(42));
        assertEquals(a.n, b.n);
        assertEquals(a.x[a.n - 1], b.x[b.n - 1], 0);
        assertEquals(a.made, b.made);
    }

    @Test
    public void randomShots_makeRateIsPlausible_andMissesAreCommon() {
        for (double skill : new double[]{0.7, 1.0, 1.5}) {
            Random rnd = new Random(11);
            int made = 0, n = 800;
            for (int i = 0; i < n; i++) {
                ShotSampler.Shot s = ShotSampler.sample(rnd, skill);
                if (ShotPhysics.simulate(s.release, s.velocity, rnd).made) made++;
            }
            double rate = made / (double) n;
            System.out.printf("skill %.1f: make rate %.0f%%%n", skill, 100 * rate);
            assertTrue("skill " + skill + " make rate " + rate, rate > 0.15 && rate < 0.80);
        }
    }
}
