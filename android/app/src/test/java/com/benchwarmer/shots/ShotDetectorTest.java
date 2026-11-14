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
}
