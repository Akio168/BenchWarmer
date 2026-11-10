package com.benchwarmer.ml;

/**
 * Exponential moving average: a smoothed number that doesn't jump around every frame.
 * Used for the "ms per frame" readouts.
 *
 *     average = average + alpha * (newValue - average)
 *
 * alpha = 0.1 means each new value moves the average 10% of the way towards it.
 */
public final class MovingAverage {

    private final double alpha;
    private double value;
    private boolean hasValue = false;

    public MovingAverage(double alpha) {
        if (alpha <= 0 || alpha > 1) {
            throw new IllegalArgumentException("alpha must be in (0, 1]");
        }
        this.alpha = alpha;
    }

    public void add(double sample) {
        if (!hasValue) {
            value = sample; // first sample: start right at it instead of creeping up from 0
            hasValue = true;
        } else {
            value += alpha * (sample - value);
        }
    }

    public double get() {
        return value;
    }

    public boolean hasValue() {
        return hasValue;
    }

    public void reset() {
        hasValue = false;
        value = 0;
    }
}
