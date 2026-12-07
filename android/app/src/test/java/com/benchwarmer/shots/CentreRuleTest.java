package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CentreRuleTest {

    private static ShotEvent miss(String reason) {
        return new ShotEvent(false, 10.0, 12.0, reason, 0.4);
    }

    @Test
    public void centreView_timeoutAndWaitingBecomeMakes_andKeepTheModelOpinion() {
        for (String reason : new String[]{"timeout", "decided after waiting at the rim"}) {
            ShotEvent e = ShotSession.centreRule(miss(reason), true, true);
            assertTrue(reason, e.made);
            assertEquals(0.4, e.modelMakeProbability, 1e-9);
            assertEquals(10.0, e.attemptTime, 1e-9);
            assertTrue(e.reason.contains("centre view"));
        }
    }

    @Test
    public void otherReasonsAndOtherCamerasAreUntouched() {
        ShotEvent clear = miss("came down without going through the ring");
        assertSame(clear, ShotSession.centreRule(clear, true, true));
        ShotEvent timeout = miss("timeout");
        assertSame(timeout, ShotSession.centreRule(timeout, false, true));       // side / behind view
        assertSame(timeout, ShotSession.centreRule(timeout, true, false));       // switched off
        ShotEvent make = new ShotEvent(true, 1, 2, "timeout");
        assertSame(make, ShotSession.centreRule(make, true, true));
    }

    @Test
    public void defaultIsOff() {
        assertFalse(new ShotConfig().lostBallNearRimIsMakeAtCentre);
        assertFalse(miss("timeout").made);
    }
}
