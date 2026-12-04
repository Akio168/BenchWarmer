package com.benchwarmer.tracking;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class ShooterTrackerTest {
    private static final double DT = 1 / 15.0;

    private static Detection person(double cx, double cy, double w, double h) {
        return new Detection(2, "person", 0.8f, (float) (cx - w / 2), (float) (cy - h / 2), (float) (cx + w / 2), (float) (cy + h / 2));
    }

    private static TrackPoint ballAt(double t, double x, double y) {
        return new TrackPoint(t, x, y, 0, 0, 12, true, 5);
    }

    private static double cx(Detection d) {
        return (d.left + d.right) / 2;
    }

    @Test
    public void picksTheOnePersonWhoHasTheBall() {
        ShooterTracker tr = new ShooterTracker();
        Detection last = null;
        for (int i = 0; i < 45; i++) {                                    // 3 s: A (x=200) holds the ball, B (x=450) stands
            double t = i * DT;
            last = tr.update(t, Arrays.asList(person(200, 300, 60, 160), person(450, 300, 55, 150)), ballAt(t, 215, 300));
        }
        assertNotNull(last);
        assertEquals(200, cx(last), 15);
    }

    @Test
    public void followsTheShooterAcrossFramesWithoutMixingPeopleUp() {
        ShooterTracker tr = new ShooterTracker();
        int firstId = -1, wrong = 0;
        for (int i = 0; i < 90; i++) {                                    // A walks slowly right, B is fixed: ids must not swap
            double t = i * DT;
            double ax = 200 + 2.0 * i;
            Detection d = tr.update(t, Arrays.asList(person(450, 300, 55, 150), person(ax, 300, 60, 160)), ballAt(t, ax + 15, 300));
            if (i == 30) firstId = tr.shooterId();
            if (i > 30 && (tr.shooterId() != firstId || d == null || Math.abs(cx(d) - ax) > 20)) wrong++;
        }
        assertEquals(0, wrong);
    }

    @Test
    public void switchesToAnotherPersonOnlyWhenTheBallStaysWithThem() {
        ShooterTracker tr = new ShooterTracker();
        for (int i = 0; i < 45; i++) {                                    // A has the ball for 3 s
            double t = i * DT;
            tr.update(t, Arrays.asList(person(200, 300, 60, 160), person(450, 300, 55, 150)), ballAt(t, 215, 300));
        }
        int idA = tr.shooterId();
        // The ball flickers near B for 0.3 s (a pass, a false ball): no switch yet.
        for (int i = 45; i < 50; i++) {
            double t = i * DT;
            tr.update(t, Arrays.asList(person(200, 300, 60, 160), person(450, 300, 55, 150)), ballAt(t, 460, 300));
        }
        assertEquals(idA, tr.shooterId());
        // Now B really has the ball for 4 s.
        Detection last = null;
        for (int i = 50; i < 110; i++) {
            double t = i * DT;
            last = tr.update(t, Arrays.asList(person(200, 300, 60, 160), person(450, 300, 55, 150)), ballAt(t, 460, 300));
        }
        assertTrue(tr.shooterId() != idA);
        assertEquals(450, cx(last), 15);
        assertEquals(1, tr.switchCount());
    }

    @Test
    public void keepsTheLastBoxWhenTheDetectorMissesTheShooterForAMoment_thenGivesUp() {
        ShooterTracker tr = new ShooterTracker();
        for (int i = 0; i < 30; i++) {
            double t = i * DT;
            tr.update(t, Arrays.asList(person(200, 300, 60, 160)), ballAt(t, 215, 300));
        }
        Detection held = tr.update(30 * DT + 0.4, Collections.<Detection>emptyList(), null);        // 0.4 s of nothing
        assertNotNull("holds the last box", held);
        assertEquals(200, cx(held), 5);
        assertNull("gives up after the hold time", tr.update(30 * DT + 1.2, Collections.<Detection>emptyList(), null));
    }

    @Test
    public void worksWithNoOneInThePicture_andIgnoresOtherLabels() {
        ShooterTracker tr = new ShooterTracker();
        assertNull(tr.update(0, new ArrayList<Detection>(), null));
        Detection ball = new Detection(0, "ball", 0.9f, 10, 10, 20, 20);
        assertNull(tr.update(DT, Arrays.asList(ball), null));
    }

    @Test
    public void whenNobodyHasTheBallYet_theBiggestPersonIsTheGuess() {
        ShooterTracker tr = new ShooterTracker();
        Detection d = tr.update(0, Arrays.asList(person(100, 300, 30, 80), person(400, 320, 70, 190)), null);
        assertNotNull(d);
        assertEquals(400, cx(d), 5);                                       // the closer (bigger) person
    }
}
