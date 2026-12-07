package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class FramePacerTest {

    @Test
    public void savesAboutThreePerSecond_at15Fps() {
        FramePacer p = new FramePacer(0.33);
        int saved = 0;
        for (double t = 0; t < 10; t += 1.0 / 15) if (p.due(t, true)) saved++;
        assertTrue("saved " + saved, saved >= 28 && saved <= 31);
    }

    @Test
    public void savesNothingWhileInactive() {
        FramePacer p = new FramePacer(0.33);
        for (double t = 0; t < 5; t += 0.07) assertFalse(p.due(t, false));
    }

    @Test
    public void firstFrameOfANewActivePeriodIsSavedImmediately() {
        FramePacer p = new FramePacer(0.33);
        assertTrue(p.due(10.0, true));
        assertFalse(p.due(10.1, true));
        p.due(10.2, false);
        assertTrue(p.due(10.25, true));
    }

    @Test
    public void slowFramesAreAllSaved() {
        FramePacer p = new FramePacer(0.33);
        assertEquals(true, p.due(0, true));
        assertEquals(true, p.due(0.5, true));
        assertEquals(true, p.due(1.0, true));
    }
}
