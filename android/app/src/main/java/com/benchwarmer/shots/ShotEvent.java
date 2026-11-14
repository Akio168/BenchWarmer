package com.benchwarmer.shots;

/** One finished shot: made or missed, and when. Immutable. */
public final class ShotEvent {

    public final boolean made;
    public final double attemptTime;   // seconds: when the ball rose above the rim
    public final double resultTime;    // seconds: when the result was decided
    public final String reason;        // short explanation, handy for debugging/tuning

    public ShotEvent(boolean made, double attemptTime, double resultTime, String reason) {
        this.made = made;
        this.attemptTime = attemptTime;
        this.resultTime = resultTime;
        this.reason = reason;
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "%s at %.2fs (%s)", made ? "MAKE" : "MISS", resultTime, reason);
    }
}
