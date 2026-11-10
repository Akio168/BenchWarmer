package com.benchwarmer.ml;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MovingAverageTest {

    @Test
    public void firstSampleIsTakenAsIs_thenSmoothed() {
        MovingAverage avg = new MovingAverage(0.5);
        assertFalse(avg.hasValue());

        avg.add(10);
        assertTrue(avg.hasValue());
        assertEquals(10, avg.get(), 1e-9);

        avg.add(20); // halfway from 10 to 20
        assertEquals(15, avg.get(), 1e-9);
    }

    @Test
    public void resetForgetsHistory() {
        MovingAverage avg = new MovingAverage(0.1);
        avg.add(100);
        avg.reset();
        avg.add(5);
        assertEquals(5, avg.get(), 1e-9);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsBadAlpha() {
        new MovingAverage(0);
    }
}
