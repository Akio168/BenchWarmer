package com.benchwarmer.camera;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Unit tests for FpsCounter. These run on the PC (no phone needed). */
public class FpsCounterTest {

    private static final long MS = 1_000_000L; // one millisecond in nanoseconds

    // Frame gaps rounded UP, so that N gaps add up to at least one full second.
    private static final long GAP_30_FPS = 33_333_334L;
    private static final long GAP_15_FPS = 66_666_667L;

    @Test
    public void noFpsBeforeOneSecond() {
        FpsCounter counter = new FpsCounter();
        for (int i = 0; i < 10; i++) {
            assertFalse(counter.onFrame(i * 50 * MS)); // 10 frames over 0.45 s
        }
        assertEquals(0.0, counter.getFps(), 0.0);
    }

    @Test
    public void steady30FpsIsReportedAs30() {
        FpsCounter counter = new FpsCounter();
        boolean updated = false;
        for (int i = 0; i <= 30; i++) { // first frame starts the clock, then 30 more
            updated = counter.onFrame(i * GAP_30_FPS);
        }
        assertTrue(updated);
        assertEquals(30.0, counter.getFps(), 0.5);
    }

    @Test
    public void fpsUpdatesWhenFrameRateDrops() {
        FpsCounter counter = new FpsCounter();
        long t = 0;
        for (int i = 0; i <= 30; i++) { // one second at 30 FPS
            t = i * GAP_30_FPS;
            counter.onFrame(t);
        }
        for (int i = 1; i <= 15; i++) { // next second at 15 FPS
            counter.onFrame(t + i * GAP_15_FPS);
        }
        assertEquals(15.0, counter.getFps(), 0.5);
    }
}
