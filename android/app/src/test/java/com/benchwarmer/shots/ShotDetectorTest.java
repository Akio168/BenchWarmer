package com.benchwarmer.shots;

import static com.benchwarmer.shots.BallPathSim.RIM_CX;
import static com.benchwarmer.shots.BallPathSim.RIM_LINE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/**
 * Make/miss logic on simulated shots. The shooter stands at x=150 (left), the rim is at x≈430.
 * Each test describes one kind of shot and checks the verdict.
 */
public class ShotDetectorTest {

    private static String describe(List<ShotEvent> events) {
        return events.toString();
    }

    @Test
    public void cleanMake() {
        List<ShotEvent> e = new BallPathSim(150, 380).shotThrough(100, RIM_CX, RIM_LINE, 0.5).run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void shortMiss_comesDownInFrontOfRim() {
        List<ShotEvent> e = new BallPathSim(150, 380).shotThrough(110, 375, RIM_LINE, 0.6).run();
        assertEquals(describe(e), 1, e.size());
        assertFalse(describe(e), e.get(0).made);
    }

    @Test
    public void longMiss_comesDownBehindRim() {
        List<ShotEvent> e = new BallPathSim(150, 380).shotThrough(90, 490, RIM_LINE, 0.6).run();
        assertEquals(describe(e), 1, e.size());
        assertFalse(describe(e), e.get(0).made);
    }

    @Test
    public void airball_wellShort() {
        List<ShotEvent> e = new BallPathSim(150, 380).shotThrough(150, 320, RIM_LINE, 0.8).run();
        assertEquals(describe(e), 1, e.size());
        assertFalse(describe(e), e.get(0).made);
    }

    @Test
    public void rimOut_entersThenPopsUpAndAway() {
        // Flies to the rim, hits the back of the rim inside the rim box (between its middle line and
        // bottom edge, y 211), then bounces up and out to the right.
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX, RIM_LINE, 0);
        sim.moveTo(RIM_CX + 4, 211).fly(200, -380, 1.2);
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertFalse(describe(e), e.get(0).made);
    }

    @Test
    public void make_ballHiddenByNet() {
        // After passing the rim line the ball is never seen again (covered by the net, then out of view).
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX, RIM_LINE, 0.6);
        sim.hideWhen(f -> f.y > RIM_LINE);
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void shortMiss_detectorMisses30PercentOfFrames() {
        for (long seed = 1; seed <= 20; seed++) {
            BallPathSim sim = new BallPathSim(150, 380).shotThrough(110, 375, RIM_LINE, 0.6);
            sim.dropRandom(0.3, seed);
            List<ShotEvent> e = sim.run();
            assertEquals("seed " + seed + " " + describe(e), 1, e.size());
            assertFalse("seed " + seed + " " + describe(e), e.get(0).made);
        }
    }

    @Test
    public void make_detectorMisses30PercentOfFrames() {
        for (long seed = 1; seed <= 20; seed++) {
            BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX, RIM_LINE, 0.5);
            sim.dropRandom(0.3, seed);
            List<ShotEvent> e = sim.run();
            assertEquals("seed " + seed + " " + describe(e), 1, e.size());
            assertTrue("seed " + seed + " " + describe(e), e.get(0).made);
        }
    }

    @Test
    public void make_withFalseBallElsewhere() {
        // A round lamp in the top-left corner is detected as a "ball" in every frame.
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX, RIM_LINE, 0.5);
        sim.falseBallAt(40, 40, 0.5f);
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void dribbling_isNotAnAttempt() {
        BallPathSim sim = new BallPathSim(150, 380);
        for (int i = 0; i < 6; i++) {
            sim.fly(0, 300, 0.25);       // down to the floor
            sim.fly(0, -300, 0.25);      // back up to the hand
        }
        assertTrue(describe(sim.run()), sim.run().isEmpty());
    }

    @Test
    public void twoShotsInARow_makeThenMiss() {
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX, RIM_LINE, 0.6);
        sim.hold(1.5);                                   // ball under the hoop / being retrieved
        BallPathSim second = new BallPathSim(150, 380);  // shooter shoots again from the same spot
        second.shotThrough(110, 375, RIM_LINE, 0.6);
        for (BallPathSim.Frame f : second.frames) {      // append, shifted in time
            BallPathSim.Frame g = new BallPathSim.Frame(f.t + sim.frames.size() * BallPathSim.DT, f.x, f.y);
            sim.frames.add(g);
        }
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 2, e.size());
        assertTrue(describe(e), e.get(0).made);
        assertFalse(describe(e), e.get(1).made);
    }

    // ---- Rim bounces, roll-ins and bank shots (slow or unusual entries) --------------------------

    /** Rim box: x 400–460 (centre 430, width 60), y 200–215, ring line 203.75. */
    private static final double RIM_TOP = 200;

    @Test
    public void rollIn_bouncesOnFrontRimThenDropsInSlowly() {
        // Hits the front of the rim, small bounce, rolls to the middle, then drops in slowly
        // (too slow for the normal "enters the ring" check).
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX - 26, RIM_TOP - 6, 0);
        sim.moveTo(RIM_CX - 26, RIM_TOP - 6).fly(60, -180, 0.3);   // little bounce up off the front rim
        sim.moveTo(sim.frames.get(sim.frames.size() - 1).x, RIM_TOP - 4).roll(RIM_CX - sim.frames.get(sim.frames.size() - 1).x, 0.4);
        sim.fly(0, 0, 0.6);                                         // drops through the middle
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void rollIn_longRattleStillCountsAfterTwoAndAHalfSeconds() {
        // Ball arrives at the rim, then rattles around on it for 1.8 s before dropping in -
        // the whole shot takes longer than the normal 2.5 s timeout.
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX + 20, RIM_TOP - 6, 0);
        sim.moveTo(RIM_CX + 20, RIM_TOP - 6).roll(-30, 0.6).roll(25, 0.6).roll(-15, 0.6);
        sim.fly(0, 0, 0.6);
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void rollIn_hiddenByTheNet() {
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX + 20, RIM_TOP - 6, 0);
        sim.moveTo(RIM_CX + 20, RIM_TOP - 6).roll(-20, 0.5);
        sim.fly(0, 40, 0.8);
        sim.hideWhen(f -> f.y > RIM_TOP + 6);          // net hides it once it drops into the ring
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void rollsOffTheFrontRim_isAMiss() {
        // Comes off the backboard, rolls across the rim towards the shooter and falls off the
        // FRONT edge (like the backboard roll-off in the real test video).
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(100, RIM_CX + 15, RIM_TOP - 6, 0);
        sim.moveTo(RIM_CX + 15, RIM_TOP - 6).roll(-50, 0.5);   // ends at x 395: just past the front edge
        sim.fly(-60, 0, 0.7);
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertFalse(describe(e), e.get(0).made);
    }

    @Test
    public void bankShot_offTheBackboardAndIn() {
        // Goes past the rim to the backboard (x 475), bounces back and drops through the middle.
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(90, 475, 160, 0);
        sim.moveTo(475, 160).fly(-187, 50, 0.8);
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void bankShot_ballHiddenAtTheBackboard() {
        // Same bank shot, but the detector loses the ball near the backboard (x > 450), so the
        // tracker has to cope with the sudden change of direction.
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(90, 475, 160, 0);
        sim.moveTo(475, 160).fly(-187, 50, 0.8);
        sim.hideWhen(f -> f.x > 450);
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    // ---- Ball out of view above the frame, then hidden by the net (real court, 2026-11-30) -------
    // On the developer's court the rim is near the TOP of the picture: a high shot leaves the frame,
    // comes back just above the rim and goes straight into the net, so the ball is (almost) never
    // seen entering the ring. Its next sighting is when it drops out under the net.

    /** Top of the picture in these tests: the ball is invisible above this y. */
    private static final double FRAME_TOP = 120;
    /** The net hides the ball from just above the ring down to a little below the rim box. */
    private static final double NET_BOTTOM = 225;

    @Test
    public void swish_outOfViewAboveThenHiddenByNet_isAMake() {
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(40, RIM_CX, RIM_LINE, 0.5);
        sim.hideWhen(f -> f.y < FRAME_TOP || (f.y > RIM_TOP - 10 && f.y < NET_BOTTOM));
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void swish_outOfViewAbove_seenOnlyUnderTheNet_isAMake() {
        // Not even one frame between the top of the picture and the rim: the ball is next seen
        // under the net.
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(40, RIM_CX, RIM_LINE, 0.5);
        sim.hideWhen(f -> f.y < NET_BOTTOM && f.t > 0.3);
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertTrue(describe(e), e.get(0).made);
    }

    @Test
    public void outOfViewAbove_thenComesDownBesideTheRim_isAMiss() {
        // Same visibility, but the ball lands a rim width short of the centre.
        BallPathSim sim = new BallPathSim(150, 380).shotThrough(40, RIM_CX - 60, RIM_LINE, 0.5);
        sim.hideWhen(f -> f.y < FRAME_TOP || (f.y > RIM_TOP - 10 && f.y < NET_BOTTOM));
        List<ShotEvent> e = sim.run();
        assertEquals(describe(e), 1, e.size());
        assertFalse(describe(e), e.get(0).made);
    }

    @Test
    public void swish_hiddenByNet_detectorMisses30PercentOfFrames() {
        for (long seed = 1; seed <= 20; seed++) {
            BallPathSim sim = new BallPathSim(150, 380).shotThrough(40, RIM_CX, RIM_LINE, 0.5);
            // Random misses on the way down to the rim. (Not on the fast rise or the short fall
            // under the net: this simulated ball leaves the picture ~3 frames after the net, and a
            // tracker can't restart from 1-2 detections - a separate limit, not this rule's.)
            java.util.Random r = new java.util.Random(seed);
            sim.hideWhen(f -> (f.t > 0.45 && f.y < RIM_TOP && r.nextDouble() < 0.3)
                    || f.y < FRAME_TOP || (f.y > RIM_TOP - 10 && f.y < NET_BOTTOM));
            List<ShotEvent> e = sim.run();
            assertEquals("seed " + seed + " " + describe(e), 1, e.size());
            assertTrue("seed " + seed + " " + describe(e), e.get(0).made);
        }
    }

    @Test
    public void stats() {
        ShotStats s = new ShotStats();
        assertEquals(0, s.percent(), 1e-9);
        s.add(new ShotEvent(true, 0, 1, ""));
        s.add(new ShotEvent(false, 2, 3, ""));
        s.add(new ShotEvent(true, 4, 5, ""));
        assertEquals(3, s.attempts());
        assertEquals(2, s.makes());
        assertEquals(66.67, s.percent(), 0.01);
    }

    // ---- Persistence: a ball seen in a single frame must not start an attempt (candidate fix A) ----

    private static com.benchwarmer.tracking.TrackPoint seenAbove(double t, int hits) {
        // rim box top is y = 200; y = 150 is well above it.
        return new com.benchwarmer.tracking.TrackPoint(t, 430, 150, 0, -200, 14, true, hits);
    }

    @Test
    public void byDefault_aSingleSightingAboveTheRimIsIgnored_butOneHitIsAllowedBySetting() {
        ShotDetector d = new ShotDetector();                       // default minTrackHits = 2 since 2026-12-08
        d.update(1.0, seenAbove(1.0, 1), BallPathSim.RIM);
        assertEquals(ShotDetector.Phase.IDLE, d.phase());
        ShotConfig one = new ShotConfig();
        one.minTrackHits = 1;                                      // the old behaviour (a ball leaving the picture top and seen once)
        ShotDetector d1 = new ShotDetector(one);
        d1.update(1.0, seenAbove(1.0, 1), BallPathSim.RIM);
        assertEquals(ShotDetector.Phase.IN_FLIGHT, d1.phase());
    }

    @Test
    public void withMinTrackHits_aSingleFalseSightingAboveTheRimIsIgnored() {
        ShotConfig cfg = new ShotConfig();
        cfg.minTrackHits = 2;
        ShotDetector d = new ShotDetector(cfg);
        d.update(1.0, seenAbove(1.0, 1), BallPathSim.RIM);
        assertEquals(ShotDetector.Phase.IDLE, d.phase());
        d.update(1.07, seenAbove(1.07, 2), BallPathSim.RIM);          // seen again: now it counts
        assertEquals(ShotDetector.Phase.IN_FLIGHT, d.phase());
    }
}
