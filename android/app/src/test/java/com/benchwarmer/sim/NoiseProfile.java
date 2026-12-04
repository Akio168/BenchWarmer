package com.benchwarmer.sim;

/**
 * Every ASSUMED number about how the real detector behaves, in one place. These are educated guesses
 * (checked against the numbers we have in SimCalibrationReportTest), not measurements: the model's
 * ball recall on the test set was 0.76, and the net/frame-edge behaviour comes from the 2026-11-30
 * court session. Change them here and re-run the report to see how much the conclusions depend on them.
 */
public final class NoiseProfile {

    /** Chance the detector finds a clearly visible, big enough ball. */
    public double ballDetectMax = 0.95;
    /** Ball diameter (in pixels of the 320x320 model input) at which the chance is half of the maximum. */
    public double ballSizeD50 = 4.0;
    /** How quickly the chance rises with size (smaller = steeper). */
    public double ballSizeWidth = 1.2;
    /** Motion blur: if the ball moves further than this many ball diameters between frames, the chance drops. */
    public double blurRatio1 = 3.0, blurFactor1 = 0.7;
    public double blurRatio2 = 5.0, blurFactor2 = 0.45;
    /** While the ball is inside the net (strings in front of it) it is hidden this often. */
    public double netHiddenProb = 0.85;
    /** If the shooter's body is between the camera and the ball, the chance is multiplied by this. */
    public double bodyOcclusionFactor = 0.05;

    /** Chance the rim box is found in a frame, normally and while the ball overlaps it. */
    public double rimDetectProb = 0.92;
    public double rimDetectProbBallOver = 0.65;
    /** Jitter of each rim box edge, as a fraction of the box size. */
    public double rimEdgeNoiseRel = 0.02;

    /**
     * The detector's ball boxes come out bigger than the true ball (blur, generous labels): in the 4 real
     * test videos the ball box is ~0.7 of the rim box width, a physical ball would give ~0.5, so ~1.3-1.4x.
     * Fitted to those 4 videos only - an assumption.
     */
    public double ballBoxScale = 1.3;

    /** Ball box jitter: a fraction of the ball size, plus a fixed amount (pixels at 640 wide). */
    public double ballPosNoiseRel = 0.06;
    public double ballPosNoisePx640 = 1.0;

    /**
     * Random false "balls" (a lamp, a head): per frame. Default OFF for a fixed one (a ball lying still,
     * detected in 90 % of frames): whether a placement's few sessions happened to draw one would
     * otherwise decide the comparison between placements. It is run as a separate stress scenario
     * (SimRulesReportTest sets this to 1.0).
     */
    public double falseBallPerFrame = 0.03;
    public double staticFalseBallSessionProb = 0.0;

    /** The app ignores detections below this confidence. */
    public double minScore = 0.35;
}
