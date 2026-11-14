package com.benchwarmer.shots;

import static com.benchwarmer.shots.BallPathSim.RIM;
import static com.benchwarmer.shots.BallPathSim.RIM_CX;
import static com.benchwarmer.shots.BallPathSim.RIM_LINE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * ShotSession = rim tracker + ball tracker + make/miss + score, as used by the app.
 * Focus here: motion compensation (shaky camera) and pausing while the phone moves.
 */
public class ShotSessionTest {

    /** Camera shake: the whole picture is shifted by (dx, dy) in each frame. */
    private static double[] shake(double t, Random r, double amp) {
        return new double[]{
                amp * Math.sin(2 * Math.PI * 3.1 * t) + r.nextGaussian() * amp * 0.3,
                amp * 0.8 * Math.cos(2 * Math.PI * 2.3 * t) + r.nextGaussian() * amp * 0.3};
    }

    private static Detection shifted(Detection d, double dx, double dy) {
        return new Detection(d.classId, d.label, d.score, (float) (d.left + dx), (float) (d.top + dy),
                (float) (d.right + dx), (float) (d.bottom + dy));
    }

    /** Runs a simulated path through a ShotSession, with every box shifted by camera shake. */
    private static List<ShotEvent> runShaky(BallPathSim sim, double amp, long seed) {
        Random r = new Random(seed);
        ShotSession session = new ShotSession();
        List<ShotEvent> events = new ArrayList<>();
        for (BallPathSim.Frame f : sim.frames) {
            double[] s = shake(f.t, r, amp);
            List<Detection> dets = new ArrayList<>();
            dets.add(shifted(RIM, s[0], s[1]));
            if (f.visible && f.y < 480) dets.add(shifted(BallPathSim.ball(f.x, f.y, 0.8f), s[0], s[1]));
            ShotEvent e = session.update(f.t, dets);
            if (e != null) events.add(e);
        }
        return events;
    }

    @Test
    public void makeIsStillAMakeWithAShakyCamera() {
        for (long seed = 1; seed <= 10; seed++) {
            // 1 s of holding the ball first, so the rim gets locked, then the shot.
            BallPathSim sim = new BallPathSim(150, 380).hold(1.0).shotThrough(100, RIM_CX, RIM_LINE, 0.5);
            List<ShotEvent> e = runShaky(sim, 16, seed);
            assertEquals("seed " + seed + " " + e, 1, e.size());
            assertTrue("seed " + seed + " " + e, e.get(0).made);
        }
    }

    @Test
    public void missIsStillAMissWithAShakyCamera() {
        for (long seed = 1; seed <= 10; seed++) {
            BallPathSim sim = new BallPathSim(150, 380).hold(1.0).shotThrough(110, 375, RIM_LINE, 0.6);
            List<ShotEvent> e = runShaky(sim, 16, seed);
            assertEquals("seed " + seed + " " + e, 1, e.size());
            assertFalse("seed " + seed + " " + e, e.get(0).made);
        }
    }

    @Test
    public void screenPositionsFollowTheCamera() {
        // The rim drawn on screen should move with the picture (reference + offset).
        ShotSession session = new ShotSession();
        for (int i = 0; i < 15; i++) session.update(i / 15.0, listOf(RIM));
        for (int i = 15; i < 25; i++) session.update(i / 15.0, listOf(shifted(RIM, 12, -6)));
        Detection shown = session.snapshot().rim;
        assertEquals(RIM.left + 12, shown.left, 1.0);
        assertEquals(RIM.top - 6, shown.top, 1.0);
    }

    @Test
    public void nothingIsCountedWhileTheCameraMoves_countingResumesAfter() {
        BallPathSim sim = new BallPathSim(150, 380).hold(1.0).shotThrough(100, RIM_CX, RIM_LINE, 0.6);
        double shotStart = 1.0, shotEnd = sim.frames.get(sim.frames.size() - 1).t;
        sim.hold(1.5);                                         // steady again, ball back with the shooter
        int firstShotFrames = sim.frames.size();
        BallPathSim second = new BallPathSim(150, 380).shotThrough(100, RIM_CX, RIM_LINE, 0.6);
        double offset = sim.frames.size() * BallPathSim.DT;
        for (BallPathSim.Frame f : second.frames) sim.frames.add(new BallPathSim.Frame(f.t + offset, f.x, f.y));

        ShotSession session = new ShotSession();
        List<ShotEvent> events = new ArrayList<>();
        for (int i = 0; i < sim.frames.size(); i++) {
            BallPathSim.Frame f = sim.frames.get(i);
            boolean moving = i < firstShotFrames && f.t >= shotStart && f.t <= shotEnd;  // phone moved during shot 1
            List<Detection> dets = listOf(RIM);
            if (f.y < 480) dets.add(BallPathSim.ball(f.x, f.y, 0.8f));
            ShotEvent e = session.update(f.t, dets, moving);
            if (moving) assertTrue(session.snapshot().paused);
            if (e != null) events.add(e);
        }
        assertEquals(events.toString(), 1, events.size());     // only the second shot counts
        assertTrue(events.get(0).made);
    }

    private static List<Detection> listOf(Detection d) {
        List<Detection> l = new ArrayList<>();
        l.add(d);
        return l;
    }
}
