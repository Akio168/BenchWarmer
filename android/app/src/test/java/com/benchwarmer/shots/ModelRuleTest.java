package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ModelRuleTest {

    private static final int BEHIND = CameraPosition.BEHIND.ordinal(), SIDE = CameraPosition.SIDELINE.ordinal(), CENTRE = CameraPosition.CENTER.ordinal();

    private static ShotEvent shot(boolean rulesMade, double p) {
        return new ShotEvent(rulesMade, 1, 2, "rules said so", p);
    }

    @Test
    public void disagreement_sidelineAndBehind_modelDecides() {
        ShotEvent e = modelRule(shot(true, 0.1), SIDE, true, 0.2, 2.5);
        assertFalse(e.made);
        assertTrue(e.reason.contains("rules said so"));
        assertEquals(0.1, e.modelMakeProbability, 1e-9);
        assertTrue(modelRule(shot(false, 0.9), BEHIND, true, 0.2, 2.5).made);
    }

    @Test
    public void agreement_changesNothing() {
        ShotEvent e = shot(true, 0.8);
        assertSame(e, modelRule(e, SIDE, true, 0.2, 2.5));
    }

    @Test
    public void centreUnknownCameraNoModelOrSwitchedOff_rulesStay() {
        ShotEvent e = shot(true, 0.1);
        assertSame(e, modelRule(e, CENTRE, true, 0.2, 2.5));
        assertSame(e, modelRule(e, -1, true, 0.2, 2.5));
        assertSame(e, modelRule(e, SIDE, false, 0.2, 2.5));
        ShotEvent none = new ShotEvent(true, 1, 2, "x");
        assertSame(none, modelRule(none, SIDE, true, 0.2, 2.5));
    }

    // ---- fix 1 (2026-12-08): the model may not turn a MISS into a MAKE unless the ball was seen close to the ring

    @Test
    public void modelMakeOverrule_needsTheBallNearTheRing() {
        ShotEvent nonShot = shot(false, 0.9);                                     // rules: miss, model: make, but the ball never came near the ring
        assertSame(nonShot, modelRule(nonShot, SIDE, true, 10.0, 2.5));    // minRadial 10 = never seen at ring height
        assertSame(nonShot, modelRule(nonShot, SIDE, true, 4.1, 2.5));
        assertTrue(modelRule(nonShot, SIDE, true, 1.79, 2.5).made);        // a real swish seen 1.79 rim widths from the ring
        assertTrue(modelRule(nonShot, SIDE, true, 0.03, 2.5).made);
    }

    @Test
    public void modelMissOverrule_isNotBlockedByTheRadius() {
        assertFalse(modelRule(shot(true, 0.1), SIDE, true, 10.0, 2.5).made);   // make -> miss needs no ring evidence
    }

    @Test
    public void radiusGuardOff_whenZero() {
        assertTrue(modelRule(shot(false, 0.9), SIDE, true, 10.0, 0).made);
    }

    // ---- fix 2 (2026-12-08): a "make" that rattled on the rim (>= N direction reversals near the rim) is a rim bounce-out

    @Test
    public void rimRattle_makeBecomesMiss_offCentre() {
        ShotEvent make = new ShotEvent(true, 1, 2, "dropped through the rim", 0.9);
        ShotEvent e = ShotSession.rattleRule(make, SIDE, 2, 2);
        assertFalse(e.made);
        assertTrue(e.reason.contains("dropped through the rim"));
        assertEquals(0.9, e.modelMakeProbability, 1e-9);
        assertFalse(ShotSession.rattleRule(make, BEHIND, 2, 3).made);
    }

    @Test
    public void rimRattle_leavesEverythingElseAlone() {
        ShotEvent make = new ShotEvent(true, 1, 2, "dropped through the rim", 0.9);
        assertSame(make, ShotSession.rattleRule(make, SIDE, 2, 1));        // only one reversal: a normal make
        assertSame(make, ShotSession.rattleRule(make, SIDE, 0, 5));        // switched off
        assertSame(make, ShotSession.rattleRule(make, CENTRE, 2, 5));      // not at the centre camera
        assertSame(make, ShotSession.rattleRule(make, -1, 2, 5));          // unknown camera
        ShotEvent miss = new ShotEvent(false, 1, 2, "timeout", 0.1);
        assertSame(miss, ShotSession.rattleRule(miss, SIDE, 2, 5));        // a miss stays a miss
    }

    // ---- 2026-12-23: the model trained on real shots decides; the simulation model is the fall-back

    @Test
    public void realShotModelDecides_whenThereIsOne() {
        ShotEvent e = shot(false, 0.1).withRealModelProbability(0.9);
        assertEquals(0.9, ShotSession.decidingProbability(e, true), 1e-9);
        assertEquals(0.1, ShotSession.decidingProbability(e, false), 1e-9);
        assertEquals(0.1, ShotSession.decidingProbability(shot(false, 0.1), true), 1e-9);    // no real-shot model
        assertTrue(ShotSession.modelRule(e, ShotSession.decidingProbability(e, true), SIDE, true, 0.2, 2.5).made);
    }

    /** The old form of the call: decide by the event's simulation-model probability. */
    private static ShotEvent modelRule(ShotEvent e, int camera, boolean enabled, double minRadial, double maxRadialForMake) {
        return ShotSession.modelRule(e, e.modelMakeProbability, camera, enabled, minRadial, maxRadialForMake);
    }
}
