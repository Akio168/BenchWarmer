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

    // ---- User corrections (tap "Fix last shot") -------------------------------------------------

    /** A session that has just seen one clean make (so: 1 / 1). */
    private static ShotSession sessionAfterOneMake() {
        BallPathSim sim = new BallPathSim(150, 380).hold(1.0).shotThrough(100, RIM_CX, RIM_LINE, 0.6);
        ShotSession session = new ShotSession();
        for (BallPathSim.Frame f : sim.frames) {
            List<Detection> dets = listOf(RIM);
            if (f.y < 480) dets.add(BallPathSim.ball(f.x, f.y, 0.8f));
            session.update(f.t, dets);
        }
        assertEquals(1, session.attempts());
        assertEquals(1, session.makes());
        return session;
    }

    @Test
    public void flipLastShot_changesMakeToMiss_andBackAgain() {
        ShotSession s = sessionAfterOneMake();
        ShotEvent fixed = s.flipLastShot();
        assertFalse(fixed.made);
        assertEquals(1, s.attempts());
        assertEquals(0, s.makes());
        assertFalse(s.snapshot().lastShot.made);
        assertTrue(s.flipLastShot().made);                      // second tap flips it back
        assertEquals(1, s.makes());
    }

    @Test
    public void discardLastShot_removesItFromTheScore_andOnlyOnce() {
        ShotSession s = sessionAfterOneMake();
        assertTrue(s.discardLastShot().made);
        assertEquals(0, s.attempts());
        assertEquals(0, s.makes());
        assertEquals(null, s.discardLastShot());                // nothing left to discard
        assertEquals(null, s.flipLastShot());
    }

    @Test
    public void corrections_doNothingBeforeTheFirstShot() {
        ShotSession s = new ShotSession();
        assertEquals(null, s.flipLastShot());
        assertEquals(null, s.discardLastShot());
        assertEquals(0, s.attempts());
    }

    @Test
    public void shotsAreStillCountedAfterACorrection() {
        ShotSession s = sessionAfterOneMake();
        s.flipLastShot();                                       // 0 / 1
        BallPathSim second = new BallPathSim(150, 380).shotThrough(100, RIM_CX, RIM_LINE, 0.6);
        double offset = 10;                                     // well after the first shot (seconds)
        ShotEvent last = null;
        for (BallPathSim.Frame f : second.frames) {
            List<Detection> dets = listOf(RIM);
            if (f.y < 480) dets.add(BallPathSim.ball(f.x, f.y, 0.8f));
            ShotEvent e = s.update(f.t + offset, dets);
            if (e != null) last = e;
        }
        assertTrue(String.valueOf(last), last != null && last.made);
        assertEquals(2, s.attempts());
        assertEquals(1, s.makes());                             // the corrected miss + the new make
    }

    // ---- Bigger frames (1280 wide) ---------------------------------------------------------------

    private static Detection scaled(Detection d, double k) {
        return new Detection(d.classId, d.label, d.score, (float) (d.left * k), (float) (d.top * k),
                (float) (d.right * k), (float) (d.bottom * k));
    }

    @Test
    public void sameShotAtDoubleResolution_givesTheSameVerdicts() {
        for (long seed = 1; seed <= 10; seed++) {
            for (int kind = 0; kind < 2; kind++) {              // 0 = make, 1 = short miss
                BallPathSim sim = new BallPathSim(150, 380).hold(1.0);
                if (kind == 0) sim.shotThrough(100, RIM_CX, RIM_LINE, 0.5);
                else sim.shotThrough(110, 375, RIM_LINE, 0.6);
                sim.dropRandom(0.2, seed);
                ShotSession small = new ShotSession();
                ShotSession big = new ShotSession();
                big.setFrameWidth(1280);
                List<ShotEvent> a = new ArrayList<>(), b = new ArrayList<>();
                for (BallPathSim.Frame f : sim.frames) {
                    List<Detection> d1 = listOf(RIM);
                    if (f.visible && f.y < 480) d1.add(BallPathSim.ball(f.x, f.y, 0.8f));
                    List<Detection> d2 = new ArrayList<>();
                    for (Detection d : d1) d2.add(scaled(d, 2));
                    ShotEvent e1 = small.update(f.t, d1), e2 = big.update(f.t, d2);
                    if (e1 != null) a.add(e1);
                    if (e2 != null) b.add(e2);
                }
                assertEquals("seed " + seed + " kind " + kind, a.toString(), b.toString());
                assertEquals("seed " + seed + " kind " + kind, 1, b.size());
            }
        }
    }

    private static List<Detection> listOf(Detection d) {
        List<Detection> l = new ArrayList<>();
        l.add(d);
        return l;
    }

    /** Feeds one simulated make through a session, starting at time t0; returns the events. */
    private static List<ShotEvent> playMake(ShotSession session, double t0) {
        BallPathSim sim = new BallPathSim(150, 380).hold(1.0).shotThrough(100, RIM_CX, RIM_LINE, 0.6).hold(2.0);
        List<ShotEvent> events = new ArrayList<>();
        for (BallPathSim.Frame f : sim.frames) {
            List<Detection> dets = new ArrayList<>();
            dets.add(RIM);
            if (f.visible && f.y < 480) dets.add(BallPathSim.ball(f.x, f.y, 0.8f));
            ShotEvent e = session.update(t0 + f.t, dets);
            if (e != null) events.add(e);
        }
        return events;
    }

    @Test
    public void beforeStartNothingIsCounted_startCounts_endStopsCounting() {
        ShotSession session = new ShotSession();
        session.setCounting(false);
        assertEquals(0, playMake(session, 0).size());                 // watching only
        assertEquals(0, session.attempts());
        assertTrue("the rim should already be locked before Start", session.liveRim() != null);

        session.startSession();
        assertEquals(1, playMake(session, 100).size());
        assertEquals(1, session.attempts());

        session.setCounting(false);                                   // End
        assertEquals(0, playMake(session, 200).size());
        assertEquals("the finished score stays on screen", 1, session.attempts());

        session.startSession();                                       // the next session begins at 0/0
        assertEquals(0, session.attempts());
        assertEquals(1, playMake(session, 300).size());
        assertEquals(1, session.attempts());
    }
}
