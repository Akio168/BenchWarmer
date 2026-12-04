package com.benchwarmer.shots;

/** One finished shot: made or missed, and when. Immutable. */
public final class ShotEvent {

    public final boolean made;
    public final double attemptTime;   // seconds: when the ball rose above the rim
    public final double resultTime;    // seconds: when the result was decided
    public final String reason;        // short explanation, handy for debugging/tuning
    /**
     * The trained make/miss model's probability that this shot was a make (0..1), or NaN if there is
     * no model. For now it only runs in the background (logged in the recording); the verdict
     * ({@link #made}) is still the rules'.
     */
    public final double modelMakeProbability;

    public ShotEvent(boolean made, double attemptTime, double resultTime, String reason) {
        this(made, attemptTime, resultTime, reason, Double.NaN);
    }

    public ShotEvent(boolean made, double attemptTime, double resultTime, String reason, double modelMakeProbability) {
        this.made = made;
        this.attemptTime = attemptTime;
        this.resultTime = resultTime;
        this.reason = reason;
        this.modelMakeProbability = modelMakeProbability;
    }

    /** The same shot with the model's opinion attached. */
    public ShotEvent withModelProbability(double p) {
        return new ShotEvent(made, attemptTime, resultTime, reason, p);
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "%s at %.2fs (%s)", made ? "MAKE" : "MISS", resultTime, reason);
    }
}
