package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.PoseResult;

import org.junit.Test;

import java.util.List;

public class HandTrackerTest {

    /** A pose with only the two wrists set (normalised 0..1 picture coordinates). */
    private static PoseResult pose(double lx, double ly, float lv, double rx, double ry, float rv) {
        PoseResult p = new PoseResult();
        p.x[PoseResult.LEFT_WRIST] = (float) lx;
        p.y[PoseResult.LEFT_WRIST] = (float) ly;
        p.visibility[PoseResult.LEFT_WRIST] = lv;
        p.x[PoseResult.RIGHT_WRIST] = (float) rx;
        p.y[PoseResult.RIGHT_WRIST] = (float) ry;
        p.visibility[PoseResult.RIGHT_WRIST] = rv;
        return p;
    }

    @Test
    public void xIsMirroredForTheFrontCamera_andScaledByTheAspect() {
        HandTracker h = new HandTracker(1.5);
        h.update(1.0, pose(0.25, 0.60, 1f, 0.0, 0.0, 0f));
        List<StarGame.Hand> hands = h.hands(1.0);
        assertEquals(1, hands.size());
        assertEquals((1.0 - 0.25) * 1.5, hands.get(0).x, 1e-6);
        assertEquals(0.60, hands.get(0).y, 1e-6);
        assertEquals(0.09, hands.get(0).radius, 1e-9);
    }

    @Test
    public void aWristThePoseModelIsNotSureAboutIsIgnored() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.2f, 0.7, 0.5, 0.2f));
        assertTrue(h.hands(1.0).isEmpty());
    }

    @Test
    public void bothHandsAreReturned() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        assertEquals(2, h.hands(1.0).size());
    }

    @Test
    public void aLostHandIsHeldForThreeTenthsOfASecond_thenDropped() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        assertEquals(2, h.hands(1.2).size());
        assertTrue(h.hands(1.4).isEmpty());
    }

    @Test
    public void aNewPoseRefreshesTheHold() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        h.update(1.25, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        assertEquals(2, h.hands(1.5).size());
    }

    @Test
    public void aMovingWristIsPredictedForwardButNeverMoreThanTheLimit() {
        HandTracker.Config noPredict = new HandTracker.Config();
        noPredict.predictSec = 0.0;
        HandTracker plain = new HandTracker(1.0, noPredict);
        HandTracker predicting = new HandTracker(1.0);
        double[] xs = {0.50, 0.55, 0.60, 0.65, 0.70};     // 0.05 per 0.05 s = 1.0 picture-heights per second
        double t = 1.0;
        for (double x : xs) {
            plain.update(t, pose(x, 0.5, 1f, 0, 0, 0f));
            predicting.update(t, pose(x, 0.5, 1f, 0, 0, 0f));
            t += 0.05;
        }
        double tNow = t - 0.05;
        StarGame.Hand a = plain.hands(tNow).get(0), b = predicting.hands(tNow).get(0);
        double shift = Math.hypot(b.x - a.x, b.y - a.y);
        assertTrue("some prediction expected", shift > 0.01);
        assertTrue("prediction must be clamped, was " + shift, shift <= 0.15 + 1e-9);
        assertTrue("moving right in the picture = moving left on the mirrored screen", b.x < a.x);
    }

    @Test
    public void aHugeJumpIsNotTurnedIntoAHugeSpeed() {
        // Full-width jump: even after One Euro smoothing the hand moves more than jumpDist (0.5),
        // so the guard must trigger. The premise is asserted below, so the test cannot pass vacuously.
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.05, 0.5, 1f, 0, 0, 0f));
        h.update(1.1, pose(0.95, 0.5, 1f, 0, 0, 0f));       // the pose model switched to another arm / person
        HandTracker.Config noPredict = new HandTracker.Config();
        noPredict.predictSec = 0.0;
        HandTracker ref = new HandTracker(1.0, noPredict);
        ref.update(1.0, pose(0.05, 0.5, 1f, 0, 0, 0f));
        ref.update(1.1, pose(0.95, 0.5, 1f, 0, 0, 0f));
        StarGame.Hand a = ref.hands(1.1).get(0), b = h.hands(1.1).get(0);
        assertEquals(a.x, b.x, 1e-9);                         // no extrapolation after a jump

        // Premise: the plain tracker really moved more than jumpDist across the jump.
        HandTracker before = new HandTracker(1.0, noPredict);
        before.update(1.0, pose(0.05, 0.5, 1f, 0, 0, 0f));
        double xBefore = before.hands(1.0).get(0).x;
        assertTrue("jump premise: moved " + Math.abs(a.x - xBefore) + " must exceed jumpDist 0.5",
                Math.abs(a.x - xBefore) > 0.5);
    }

    @Test
    public void aFastWristIsClampedToMaxShift() {
        // 0.15 per 0.05 s = 3 picture-heights per second: predictSec x speed (0.3) far exceeds maxShift (0.15).
        HandTracker.Config noPredict = new HandTracker.Config();
        noPredict.predictSec = 0.0;
        HandTracker plain = new HandTracker(1.0, noPredict);
        HandTracker predicting = new HandTracker(1.0);
        double t = 1.0;
        for (double x = 0.10; x <= 0.70 + 1e-9; x += 0.15) {
            plain.update(t, pose(x, 0.5, 1f, 0, 0, 0f));
            predicting.update(t, pose(x, 0.5, 1f, 0, 0, 0f));
            t += 0.05;
        }
        double tNow = t - 0.05;
        StarGame.Hand a = plain.hands(tNow).get(0), b = predicting.hands(tNow).get(0);
        double shift = Math.hypot(b.x - a.x, b.y - a.y);
        assertEquals("clamp must be active: shift should equal maxShift", new HandTracker.Config().maxShift, shift, 1e-6);
    }

    @Test
    public void slottedKeepsLeftAndRightInTheirOwnSlots() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.0, 0.0, 0f, 0.7, 0.6, 0.9f));         // only the RIGHT wrist is tracked
        StarGame.Hand[] s = h.slotted(1.0);
        assertEquals(2, s.length);
        assertTrue("left slot must stay empty", s[0] == null);
        assertEquals((1.0 - 0.7), s[1].x, 1e-6);
        assertEquals(1, h.hands(1.0).size());                         // hands() still lists only the tracked ones
    }

    @Test
    public void slottedLeftWristIsInSlotZero_andHeldOutHandsAreNull() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        StarGame.Hand[] s = h.slotted(1.0);
        assertEquals(0.7, s[0].x, 1e-6);
        assertEquals(0.3, s[1].x, 1e-6);
        StarGame.Hand[] late = h.slotted(1.5);                        // past holdSec
        assertTrue(late[0] == null && late[1] == null);
    }
}
