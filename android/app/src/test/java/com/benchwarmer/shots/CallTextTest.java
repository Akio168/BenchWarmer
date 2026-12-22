package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CallTextTest {

    @Test
    public void callsEachShotOnce_andTheStreakFromThree() {
        CallText c = new CallText();
        assertNull(c.update(0, 0, 0));
        assertEquals("Make, 1 of 1", c.update(1, 1, 1));
        assertNull(c.update(1, 1, 1));                                   // same score, next frame
        assertEquals("Make, 2 of 2", c.update(2, 2, 2));
        assertEquals("Make, 3 of 3. 3 in a row", c.update(3, 3, 3));
        assertEquals("Miss, 3 of 4", c.update(3, 4, 0));
    }

    @Test
    public void correctionsAndRemovedShots() {
        CallText c = new CallText();
        c.update(0, 1, 0);
        assertEquals("Changed to make, 1 of 1", c.update(1, 1, 1));
        assertEquals("Changed to miss, 0 of 1", c.update(0, 1, 0));
        assertEquals("Removed, 0 of 0", c.update(0, 0, 0));
    }

    @Test
    public void resetStartsAgainWithoutSayingAnything() {
        CallText c = new CallText();
        c.update(5, 8, 0);
        c.reset();
        assertNull(c.update(0, 0, 0));
        assertEquals("Miss, 0 of 1", c.update(0, 1, 0));
    }

    @Test
    public void endSentence() {
        assertEquals("Session over. 8 of 12, 67 percent", CallText.sessionOver(8, 12));
        assertEquals("Session over. No shots.", CallText.sessionOver(0, 0));
    }
}
