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
        ShotEvent e = ShotSession.modelRule(shot(true, 0.1), SIDE, true);
        assertFalse(e.made);
        assertTrue(e.reason.contains("rules said so"));
        assertEquals(0.1, e.modelMakeProbability, 1e-9);
        assertTrue(ShotSession.modelRule(shot(false, 0.9), BEHIND, true).made);
    }

    @Test
    public void agreement_changesNothing() {
        ShotEvent e = shot(true, 0.8);
        assertSame(e, ShotSession.modelRule(e, SIDE, true));
    }

    @Test
    public void centreUnknownCameraNoModelOrSwitchedOff_rulesStay() {
        ShotEvent e = shot(true, 0.1);
        assertSame(e, ShotSession.modelRule(e, CENTRE, true));
        assertSame(e, ShotSession.modelRule(e, -1, true));
        assertSame(e, ShotSession.modelRule(e, SIDE, false));
        ShotEvent none = new ShotEvent(true, 1, 2, "x");
        assertSame(none, ShotSession.modelRule(none, SIDE, true));
    }
}
