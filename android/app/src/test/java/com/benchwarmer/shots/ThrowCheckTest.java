package com.benchwarmer.shots;

import static com.benchwarmer.shots.BallPathSim.RIM;
import static com.benchwarmer.shots.BallPathSim.RIM_CX;
import static com.benchwarmer.shots.BallPathSim.RIM_LINE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.TrackPoint;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class ThrowCheckTest {

    private static final double W = RIM.width();                       // one rim width in pixels
    private static final double RING_Y = RIM.top + new ShotConfig().rimLineFraction * RIM.height();

    /** A track point whose position is given in rim units (u across, v down from the ring). */
    private static TrackPoint pt(double t, double u, double v, boolean measured) {
        return new TrackPoint(t, RIM_CX + u * W, RING_Y + v * W, 0, 0, 0.4 * W, measured);
    }

    private static ThrowCheck.Verdict judge(List<TrackPoint> window, boolean rulesMade) {
        ThrowCheck.Fit fit = ThrowCheck.fit(window, RIM, new ShotConfig().rimLineFraction);
        ShotConfig c = new ShotConfig();
        return ThrowCheck.judge(fit, rulesMade, c.throwMinPoints, c.throwMinSpan, c.throwStaticV, c.throwStaticU, c.throwMinPointsForMiss);
    }

    /** A throw: v(t) = 11 (t - 0.5)^2 - 2 in rim widths (gravity about 22 rim widths per second squared), drifting 2 rim widths sideways. */
    private static List<TrackPoint> throwTrack(int n) {
        List<TrackPoint> w = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            double t = i * 0.07;
            w.add(pt(t, -3 + 2 * t, 11 * (t - 0.5) * (t - 0.5) - 2, true));
        }
        return w;
    }

    @Test
    public void aThrowFitsAParabolaWithGravity() {
        ThrowCheck.Fit fit = ThrowCheck.fit(throwTrack(16), RIM, new ShotConfig().rimLineFraction);
        assertEquals(22, fit.accel, 1.0);
        assertTrue(fit.rms < 0.05);
        assertEquals(ThrowCheck.Verdict.THROW, judge(throwTrack(16), true));
        assertEquals(ThrowCheck.Verdict.THROW, judge(throwTrack(16), false));
    }

    @Test
    public void aBallHeldStillWithJitterIsNotAThrow() {
        Random r = new Random(1);
        List<TrackPoint> w = new ArrayList<>();
        for (int i = 0; i < 20; i++) w.add(pt(i * 0.07, 0.4 + 0.01 * r.nextGaussian(), -1.5 + 0.01 * r.nextGaussian(), true));
        assertEquals(ThrowCheck.Verdict.NOT_A_THROW, judge(w, false));
        assertEquals(ThrowCheck.Verdict.NOT_A_THROW, judge(w, true));       // dropped whatever the rules said
    }

    @Test
    public void aFixedFalseBallAboveTheRimIsNotAThrow() {
        List<TrackPoint> w = new ArrayList<>();
        for (int i = 0; i < 12; i++) w.add(pt(i * 0.1, 5.6, -2.0, true));
        assertEquals(ThrowCheck.Verdict.NOT_A_THROW, judge(w, false));
    }

    @Test
    public void aDribbleBounceIsNotOneParabolaButTheCheckDoesNotClaimToCatchIt() {
        // A bouncing ball: repeated parabolas. The single-parabola fit has a big residual; but a moving ball is judged a THROW
        // (the data showed no safe way to tell a dribbled ball from a tossed one, so it is left to the other rules).
        List<TrackPoint> w = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            double t = i * 0.05;
            w.add(pt(t, 0, -2.5 + 2.0 * Math.abs(Math.sin(Math.PI * t / 0.4)), true));     // bounces between 0.5 and 2.5 rim widths above the ring
        }
        ThrowCheck.Fit fit = ThrowCheck.fit(w, RIM, new ShotConfig().rimLineFraction);
        assertTrue("residual " + fit, fit.rms > 0.3);
        assertEquals(ThrowCheck.Verdict.THROW, judge(w, false));
    }

    @Test
    public void tooFewPointsCannotBeJudged_andAMakeIsNeverDropped() {
        List<TrackPoint> w = new ArrayList<>();
        w.add(pt(0.0, 0, -0.5, true));
        w.add(pt(0.07, 0, 0.3, true));          // a swish seen in two frames
        assertEquals(ThrowCheck.Verdict.CANNOT_JUDGE, judge(w, true));
    }

    @Test
    public void aMissWithHardlyAnyBallSeenIsNotAThrow() {
        List<TrackPoint> w = new ArrayList<>();
        w.add(pt(0.0, 0, -0.5, true));
        w.add(pt(0.07, 0, -1.0, true));
        assertEquals(ThrowCheck.Verdict.NOT_A_THROW, judge(w, false));
        List<TrackPoint> three = new ArrayList<>(w);
        three.add(pt(0.14, 0, -1.2, true));                  // 3 sightings are enough (poor light, 2026-12-21)
        assertTrue(judge(three, false) != ThrowCheck.Verdict.NOT_A_THROW);
    }

    @Test
    public void predictedPointsAreIgnored() {
        List<TrackPoint> w = new ArrayList<>();
        for (int i = 0; i < 20; i++) w.add(pt(i * 0.07, 0, -1.5, false));   // only predictions: nothing was measured
        ThrowCheck.Fit fit = ThrowCheck.fit(w, RIM, new ShotConfig().rimLineFraction);
        assertEquals(0, fit.n);
    }

    // ---- inside ShotSession ----

    private static List<Detection> rimAnd(Detection ball) {
        List<Detection> d = new ArrayList<>();
        d.add(RIM);
        if (ball != null) d.add(ball);
        return d;
    }

    private static ShotSession run(CameraPosition cam, boolean check, BallPathSim sim, List<ShotEvent> events) {
        ShotConfig cfg = new ShotConfig();
        cfg.throwCheck = check;
        ShotSession s = new ShotSession(cfg);
        s.setCameraPosition(cam);
        for (BallPathSim.Frame f : sim.frames) {
            ShotEvent e = s.update(f.t, rimAnd(f.visible && f.y < 480 ? BallPathSim.ball(f.x, f.y, 0.8f) : null));
            if (e != null) events.add(e);
        }
        return s;
    }

    /** A "ball" that never moves, high above the rim, seen in every frame for 3 seconds (after a second of rim only to lock the rim). */
    private static BallPathSim fixedFalseBall() {
        return new BallPathSim(430, 110).hold(4.0);
    }

    @Test
    public void sidelineSession_dropsAFixedFalseBall_andReportsItAsDropped() {
        List<ShotEvent> events = new ArrayList<>();
        ShotConfig cfg = new ShotConfig();
        ShotSession s = new ShotSession(cfg);
        s.setCameraPosition(CameraPosition.SIDELINE);
        ShotEvent dropped = null;
        for (BallPathSim.Frame f : fixedFalseBall().frames) {
            ShotEvent e = s.update(f.t, rimAnd(BallPathSim.ball(f.x, f.y, 0.8f)));
            if (e != null) events.add(e);
            ShotEvent d = s.takeDropped();
            if (d != null) dropped = d;
        }
        assertEquals("nothing counted: " + events, 0, events.size());
        assertEquals(0, s.attempts());
        assertNotNull("the dropped attempt is reported", dropped);
        assertNull("reading it clears it", s.takeDropped());
    }

    @Test
    public void sameFalseBall_isCountedWhenTheCheckIsOff_orAtTheCentreCamera() {
        List<ShotEvent> off = new ArrayList<>(), centre = new ArrayList<>();
        run(CameraPosition.SIDELINE, false, fixedFalseBall(), off);
        run(CameraPosition.CENTER, true, fixedFalseBall(), centre);
        assertTrue("check off: counted " + off, off.size() >= 1);
        assertTrue("centre camera: not touched " + centre, centre.size() >= 1);
    }

    @Test
    public void sidelineSession_realMakeAndRealMissAreStillCounted() {
        for (long seed = 1; seed <= 5; seed++) {
            List<ShotEvent> make = new ArrayList<>(), miss = new ArrayList<>();
            run(CameraPosition.SIDELINE, true, new BallPathSim(150, 380).hold(1.0).shotThrough(100, RIM_CX, RIM_LINE, 0.5), make);
            run(CameraPosition.SIDELINE, true, new BallPathSim(150, 380).hold(1.0).shotThrough(110, 375, RIM_LINE, 0.6), miss);
            assertEquals("make " + make, 1, make.size());
            assertTrue(make.get(0).made);
            assertEquals("miss " + miss, 1, miss.size());
            assertTrue(!miss.get(0).made);
        }
    }
}
