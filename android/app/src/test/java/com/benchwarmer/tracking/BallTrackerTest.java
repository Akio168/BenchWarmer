package com.benchwarmer.tracking;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class BallTrackerTest {

    private static final double DT = 1 / 15.0, G = 1200;

    private static Detection ball(double cx, double cy, float score) {
        return new Detection(0, "ball", score, (float) cx - 7, (float) cy - 7, (float) cx + 7, (float) cy + 7);
    }

    private static List<Detection> none() {
        return Collections.emptyList();
    }

    /** True position of a ball thrown from (100, 400) with v=(250, -800) under gravity. */
    private static double[] truth(double t) {
        return new double[]{100 + 250 * t, 400 - 800 * t + 0.5 * G * t * t};
    }

    @Test
    public void noTrackWithoutDetections() {
        assertNull(new BallTracker().update(0, none()));
    }

    @Test
    public void predictsThroughAGapInDetections() {
        BallTracker tr = new BallTracker();
        int frame = 0;
        for (; frame < 10; frame++) {                       // 10 frames seen
            double[] p = truth(frame * DT);
            tr.update(frame * DT, Arrays.asList(ball(p[0], p[1], 0.8f)));
        }
        TrackPoint last = null;
        for (; frame < 15; frame++) {                       // then 5 frames missed (0.33 s)
            last = tr.update(frame * DT, none());
            assertNotNull("track lost too early at frame " + frame, last);
            assertFalse(last.measured);
        }
        double[] p = truth((frame - 1) * DT);
        double err = Math.hypot(last.x - p[0], last.y - p[1]);
        assertTrue("prediction off by " + err + " px", err < 15);
    }

    @Test
    public void givesUpAfterMaxCoastTime() {
        BallTracker tr = new BallTracker();
        tr.update(0, Arrays.asList(ball(100, 100, 0.8f)));
        TrackPoint p = null;
        for (int i = 1; i <= 10; i++) p = tr.update(i * DT, none());   // 0.67 s > 0.5 s
        assertNull(p);
    }

    @Test
    public void staysOnTrackedBallWhenAFalseDetectionAppears() {
        // Once a ball is being tracked, a more confident "ball" far away must not steal the track.
        // (With NO track yet, the tracker starts on the most confident detection - by design.)
        BallTracker tr = new BallTracker();
        for (int i = 0; i < 8; i++) {
            double[] p = truth(i * DT);
            List<Detection> dets = i == 0
                    ? Arrays.asList(ball(p[0], p[1], 0.7f))
                    : Arrays.asList(ball(p[0], p[1], 0.7f), ball(600, 50, 0.9f));
            TrackPoint tp = tr.update(i * DT, dets);
            assertTrue("jumped to the false ball at frame " + i, tp.x < 400);
        }
    }

    @Test
    public void followsTheBallAfterItBouncesOffTheBackboard() {
        // Ball flies right towards the backboard, is hidden for 3 frames while it bounces, and
        // reappears moving LEFT - far from where the tracker predicted, but close to where it was
        // last seen. The tracker must pick it up again instead of coasting on into the backboard.
        BallTracker tr = new BallTracker();
        double t = 0;
        for (int i = 0; i < 8; i++, t += DT) tr.update(t, Arrays.asList(ball(300 + 25 * i, 150, 0.8f)));
        for (int i = 0; i < 3; i++, t += DT) tr.update(t, none());            // hidden at the board
        TrackPoint p = tr.update(t, Arrays.asList(ball(440, 180, 0.8f)));     // coming back down-left
        assertNotNull(p);
        assertTrue("should be measured, not predicted", p.measured);
        assertEquals(440, p.x, 1.0);
        assertEquals(180, p.y, 1.0);
    }

    @Test
    public void weakDetectionDoesNotStartATrack() {
        assertNull(new BallTracker().update(0, Arrays.asList(ball(100, 100, 0.3f))));
    }

    @Test
    public void rimTrackerUsesMedianAndLocks() {
        RimTracker rt = new RimTracker();
        Detection good = new Detection(1, "rim", 0.9f, 400, 200, 460, 215);
        Detection bad = new Detection(1, "rim", 0.9f, 420, 190, 500, 230);   // one glitchy box
        Detection r = null;
        for (int i = 0; i < 9; i++) r = rt.update(Arrays.asList(i == 4 ? bad : good));
        assertFalse(rt.isLocked());
        r = rt.update(Arrays.asList(good));
        assertTrue(rt.isLocked());
        assertEquals(400, r.left, 1e-3);                    // the median ignored the glitch
        assertEquals(460, r.right, 1e-3);
        r = rt.update(none());                              // rim hidden this frame → keep last box
        assertEquals(400, r.left, 1e-3);
    }

    @Test
    public void rimTrackerRelocksWhenCameraMoves() {
        RimTracker rt = new RimTracker();
        Detection oldPlace = new Detection(1, "rim", 0.9f, 356, 162, 401, 190);
        Detection newPlace = new Detection(1, "rim", 0.9f, 384, 164, 432, 192);   // ~30 px to the right
        for (int i = 0; i < 15; i++) rt.update(Arrays.asList(oldPlace));
        assertTrue(rt.isLocked());
        Detection r = rt.update(Arrays.asList(newPlace));                        // one odd box: ignored
        assertEquals(356, r.left, 1e-3);
        for (int i = 0; i < 8; i++) r = rt.update(Arrays.asList(newPlace));      // keeps showing there
        assertEquals(384, r.left, 1e-3);
        assertEquals(1, rt.relockCount());
    }

    @Test
    public void rimTrackerRelocksFasterWhenOldRimIsGone() {
        RimTracker rt = new RimTracker();
        Detection oldPlace = new Detection(1, "rim", 0.9f, 356, 162, 401, 190);
        Detection newPlace = new Detection(1, "rim", 0.9f, 334, 138, 386, 172);
        for (int i = 0; i < 15; i++) rt.update(Arrays.asList(oldPlace));
        for (int i = 0; i < 20; i++) rt.update(none());               // old rim not seen for > 1 s
        Detection r = null;
        for (int i = 0; i < 3; i++) r = rt.update(Arrays.asList(newPlace));   // only 3 sightings
        assertEquals(334, r.left, 1e-3);
    }

    @Test
    public void trackSeenOnlyOnce_doesNotBlockTheRealBall() {
        // The ball is seen for ONE frame just above the rim (it came back into the picture), then
        // vanishes into the net and reappears 90 px lower. A one-frame track has no speed yet, so
        // its prediction stays put - it must not stop the tracker from picking up the ball below.
        BallTracker tr = new BallTracker();
        tr.update(0, Arrays.asList(ball(412, 160, 0.8f)));
        tr.update(DT, none());                                         // in the net
        TrackPoint p = tr.update(2 * DT, Arrays.asList(ball(441, 250, 0.8f)));
        assertNotNull(p);
        assertTrue("should follow the ball under the net: " + p, p.measured);
        assertEquals(441, p.x, 1e-6);
        assertEquals(250, p.y, 1e-6);
    }

    // ---- Fixed false balls (a ball lying still, a round lamp) ------------------------------------

    private static final float FALSE_SCORE = 0.5f;

    /** Feeds `frames` frames with only a fixed false ball at (200, 300); returns the time after them. */
    private static double fixedFalseBallFor(BallTracker tr, int frames) {
        double t = 0;
        for (int i = 0; i < frames; i++, t += DT) tr.update(t, Arrays.asList(ball(200, 300, FALSE_SCORE)));
        return t;
    }

    /** A real ball starts at (400, 400) and flies up-right, 12 frames, next to the fixed false ball. Returns how many frames the track was on it. */
    private static int followedFlyingBall(BallTracker tr, double t) {
        int followed = 0;
        for (int i = 0; i < 12; i++, t += DT) {
            double x = 400 + 20 * i, y = 400 - 25 * i;
            TrackPoint p = tr.update(t, Arrays.asList(ball(200, 300, FALSE_SCORE), ball(x, y, 0.9f)));
            if (p != null && p.measured && Math.abs(p.x - x) < 10) followed++;
        }
        return followed;
    }

    @Test
    public void withoutTheFix_aFixedFalseBallCapturesTheTracker() {
        BallTracker tr = new BallTracker();                       // staticSpotSec = 0 (off)
        double t = fixedFalseBallFor(tr, 52);
        assertEquals("the real ball is never picked up", 0, followedFlyingBall(tr, t));
    }

    @Test
    public void fixedFalseBall_isDroppedAfterTheStillTime_andTheRealBallIsFollowed() {
        BallTracker.Config cfg = new BallTracker.Config();
        cfg.staticSpotSec = 2.5;
        BallTracker tr = new BallTracker(cfg);
        double t = fixedFalseBallFor(tr, 52);                     // 3.5 s of only the fixed false ball
        int followed = followedFlyingBall(tr, t);
        assertTrue("followed " + followed + " of 12 frames", followed >= 10);
    }

    @Test
    public void aBallHeldStillForOneSecondThenThrown_isStillTracked() {
        BallTracker.Config cfg = new BallTracker.Config();
        cfg.staticSpotSec = 2.5;
        BallTracker tr = new BallTracker(cfg);
        double t = 0;
        for (int i = 0; i < 15; i++, t += DT) tr.update(t, Arrays.asList(ball(300, 300, 0.8f)));    // held 1 s
        int followed = 0;
        for (int i = 1; i <= 10; i++, t += DT) {
            double x = 300 + 25 * i, y = 300 - 30 * i;
            TrackPoint p = tr.update(t, Arrays.asList(ball(x, y, 0.8f)));
            if (p != null && p.measured && Math.abs(p.x - x) < 10) followed++;
        }
        assertEquals(10, followed);
    }

    @Test
    public void aBallHeldStillForFourSeconds_losesOnlyItsFirstMovingFrames() {
        BallTracker.Config cfg = new BallTracker.Config();
        cfg.staticSpotSec = 2.5;
        BallTracker tr = new BallTracker(cfg);
        double t = 0;
        for (int i = 0; i < 60; i++, t += DT) tr.update(t, Arrays.asList(ball(300, 300, 0.8f)));    // held 4 s: becomes a "false spot"
        int followed = 0;
        for (int i = 1; i <= 10; i++, t += DT) {
            double x = 300 + 25 * i, y = 300 - 30 * i;
            TrackPoint p = tr.update(t, Arrays.asList(ball(x, y, 0.8f)));
            if (p != null && p.measured && Math.abs(p.x - x) < 10) followed++;
        }
        assertTrue("followed " + followed + " of 10", followed >= 8);
    }

    @Test
    public void aFalseSpotIsForgottenWhenNothingIsThereAnyMore() {
        BallTracker.Config cfg = new BallTracker.Config();
        cfg.staticSpotSec = 2.5;
        BallTracker tr = new BallTracker(cfg);
        double t = fixedFalseBallFor(tr, 52);                     // the spot is now blacklisted
        for (int i = 0; i < 40; i++, t += DT) tr.update(t, Arrays.asList());      // 2.7 s of nothing there
        TrackPoint p = null;
        for (int i = 0; i < 3; i++, t += DT) p = tr.update(t, Arrays.asList(ball(200, 300, 0.8f)));
        assertNotNull(p);                                         // a ball showing up on that spot again is tracked
        assertTrue(p.measured);
    }
}
