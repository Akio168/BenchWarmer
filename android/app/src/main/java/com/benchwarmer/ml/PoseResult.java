package com.benchwarmer.ml;

/**
 * The 33 body landmarks of one person, from MediaPipe Pose.
 *
 * x and y are normalized: 0..1 across the frame width/height (multiply by the frame size to get
 * pixels). visibility is 0..1: how sure the model is that the point is visible (not hidden).
 *
 * Landmark numbers we'll use later: 15/16 = left/right wrist, 11/12 = shoulders,
 * 27/28 = ankles. Full list: https://ai.google.dev/edge/mediapipe/solutions/vision/pose_landmarker
 *
 * Plain Java, no MediaPipe types, so game/shot logic can use it in unit tests.
 */
public final class PoseResult {

    public static final int NUM_LANDMARKS = 33;
    public static final int LEFT_SHOULDER = 11, RIGHT_SHOULDER = 12;
    public static final int LEFT_WRIST = 15, RIGHT_WRIST = 16;
    public static final int LEFT_ANKLE = 27, RIGHT_ANKLE = 28;

    public final float[] x = new float[NUM_LANDMARKS];
    public final float[] y = new float[NUM_LANDMARKS];
    public final float[] visibility = new float[NUM_LANDMARKS];
}
