package com.benchwarmer.tracking;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ShakeDetectorTest {

    private static final double DT = 0.02;   // gyroscope at ~50 readings per second

    @Test
    public void stillPhoneIsSteady() {
        ShakeDetector s = new ShakeDetector();
        for (int i = 0; i < 200; i++) assertFalse(s.update(i * DT, 0.01, -0.02, 0.01));
    }

    @Test
    public void smallHandTremorIsNotMoving() {
        // ±0.15 rad/s jitter: a shaky hand, handled by motion compensation instead.
        ShakeDetector s = new ShakeDetector();
        for (int i = 0; i < 200; i++) {
            double w = (i % 2 == 0 ? 0.15 : -0.15);
            assertFalse(s.update(i * DT, w, w, 0));
        }
    }

    @Test
    public void bigMovementPausesAndSettlesAfterHalfASecond() {
        ShakeDetector s = new ShakeDetector();
        double t = 0;
        for (int i = 0; i < 30; i++, t += DT) s.update(t, 1.5, 0, 0);   // phone swung around
        assertTrue(s.isMoving());
        for (int i = 0; i < 20; i++, t += DT) s.update(t, 0, 0, 0);     // 0.4 s still: not yet
        assertTrue(s.isMoving());
        for (int i = 0; i < 30; i++, t += DT) s.update(t, 0, 0, 0);     // > 0.5 s below threshold
        assertFalse(s.isMoving());
    }
}
