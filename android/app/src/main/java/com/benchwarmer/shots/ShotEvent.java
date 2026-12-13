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
    /**
     * SHADOW model (trained on real labelled shots, added 2026-12-14): its make probability, or NaN. It never changes the verdict; it is
     * only logged in the recording (",model2=p") so the next court session can judge it on shots it has never seen.
     */
    public final double modelRealProbability;

    public ShotEvent(boolean made, double attemptTime, double resultTime, String reason) {
        this(made, attemptTime, resultTime, reason, Double.NaN);
    }

    public ShotEvent(boolean made, double attemptTime, double resultTime, String reason, double modelMakeProbability) {
        this(made, attemptTime, resultTime, reason, modelMakeProbability, Double.NaN);
    }

    public ShotEvent(boolean made, double attemptTime, double resultTime, String reason, double modelMakeProbability,
                     double modelRealProbability) {
        this.made = made;
        this.attemptTime = attemptTime;
        this.resultTime = resultTime;
        this.reason = reason;
        this.modelMakeProbability = modelMakeProbability;
        this.modelRealProbability = modelRealProbability;
    }

    /** The same shot with the model's opinion attached. */
    public ShotEvent withModelProbability(double p) {
        return new ShotEvent(made, attemptTime, resultTime, reason, p, modelRealProbability);
    }

    /** The same shot with the shadow (real-data) model's opinion attached. */
    public ShotEvent withRealModelProbability(double p) {
        return new ShotEvent(made, attemptTime, resultTime, reason, modelMakeProbability, p);
    }

    /** The same shot with another verdict and reason; both models' probabilities are kept. */
    public ShotEvent withVerdict(boolean newMade, String newReason) {
        return new ShotEvent(newMade, attemptTime, resultTime, newReason, modelMakeProbability, modelRealProbability);
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "%s at %.2fs (%s)", made ? "MAKE" : "MISS", resultTime, reason);
    }
}
