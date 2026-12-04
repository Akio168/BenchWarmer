package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ClipPlannerTest {

    private static final double DT = 1 / 15.0;

    @Test
    public void idle_buffersEverySecondFrame_andSavesOneBackgroundFramePerSecond() {
        ClipPlanner p = new ClipPlanner(2, 1.0);
        int background = 0, buffered = 0, skipped = 0;
        for (int i = 0; i < 45; i++) {                       // 3 seconds at 15 FPS, nothing happening
            ClipPlanner.Decision d = p.onFrame(i * DT, false);
            assertFalse(d.flushRing);
            if (d.action == ClipPlanner.Action.BACKGROUND) background++;
            else if (d.action == ClipPlanner.Action.BUFFER) buffered++;
            else if (d.action == ClipPlanner.Action.SKIP) skipped++;
            else throw new AssertionError("no clip frames expected while idle: " + d.action);
        }
        assertEquals(3, background);                         // t = 0, 1, 2 s
        assertEquals(22, skipped);                           // odd frames
        assertEquals(20, buffered);                          // 23 candidates minus 3 background
    }

    @Test
    public void shotStart_flushesTheRingOnce_thenClipFramesUntilItEnds() {
        ClipPlanner p = new ClipPlanner(2, 100);
        int i = 0;
        for (; i < 10; i++) p.onFrame(i * DT, false);        // warm-up
        int flushes = 0, clipFrames = 0;
        for (int k = 0; k < 20; k++, i++) {                  // 20 frames of shot
            ClipPlanner.Decision d = p.onFrame(i * DT, true);
            if (d.flushRing) flushes++;
            if (d.action == ClipPlanner.Action.CLIP) clipFrames++;
        }
        assertEquals(1, flushes);
        assertEquals(10, clipFrames);                        // every 2nd of 20
        ClipPlanner.Decision after = p.onFrame(i * DT, false);
        assertFalse(after.flushRing);
        assertTrue(after.action != ClipPlanner.Action.CLIP);
    }

    @Test
    public void flushHappensEvenWhenTheFirstShotFrameIsNotAKeptFrame() {
        ClipPlanner p = new ClipPlanner(2, 100);
        p.onFrame(0, false);                                 // frame 0 (kept)
        p.onFrame(DT, false);                                // frame 1 (skipped)
        p.onFrame(2 * DT, false);                            // frame 2 (kept)
        ClipPlanner.Decision d = p.onFrame(3 * DT, true);    // frame 3: shot starts on a skipped frame
        assertEquals(ClipPlanner.Action.SKIP, d.action);
        assertTrue(d.flushRing);
    }

    @Test
    public void twoShotsInARow_flushTwice() {
        ClipPlanner p = new ClipPlanner(1, 100);
        int flushes = 0, i = 0;
        for (int shot = 0; shot < 2; shot++) {
            for (int k = 0; k < 5; k++, i++) if (p.onFrame(i * DT, false).flushRing) flushes++;
            for (int k = 0; k < 5; k++, i++) if (p.onFrame(i * DT, true).flushRing) flushes++;
        }
        assertEquals(2, flushes);
    }
}
