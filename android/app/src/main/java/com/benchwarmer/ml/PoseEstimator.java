package com.benchwarmer.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.Connection;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.core.Delegate;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarkerResult;

import java.util.List;

/**
 * Wraps MediaPipe's Pose Landmarker (lite): finds one person's 33 body points in a frame.
 *
 * RunningMode.VIDEO = we call detectForVideo() for each frame and it returns the result right
 * away (synchronously). Each call needs a timestamp that always increases; MediaPipe uses it to
 * track the person smoothly from frame to frame.
 *
 * Not thread-safe: create, use and close on the same background thread.
 */
public final class PoseEstimator implements AutoCloseable {

    private static final String TAG = "PoseEstimator";
    public static final String MODEL_ASSET = "pose_landmarker_lite.task";

    /** Pairs of landmark indexes to connect with lines when drawing the skeleton. */
    public static final int[][] CONNECTIONS = buildConnections();

    private final PoseLandmarker landmarker;
    private final String activeDelegate;
    private long lastTimestampMs = -1;
    private double lastInferenceMs;

    private PoseEstimator(PoseLandmarker landmarker, String activeDelegate) {
        this.landmarker = landmarker;
        this.activeDelegate = activeDelegate;
    }

    /** Tries the GPU first if asked, and falls back to CPU if the GPU can't be used. */
    public static PoseEstimator create(Context context, boolean preferGpu) {
        if (preferGpu) {
            try {
                return new PoseEstimator(build(context, Delegate.GPU), "GPU");
            } catch (RuntimeException e) {
                Log.w(TAG, "Pose GPU delegate failed, using CPU: " + e.getMessage());
                return new PoseEstimator(build(context, Delegate.CPU), "CPU (GPU failed)");
            }
        }
        return new PoseEstimator(build(context, Delegate.CPU), "CPU");
    }

    private static PoseLandmarker build(Context context, Delegate delegate) {
        BaseOptions base = BaseOptions.builder()
                .setModelAssetPath(MODEL_ASSET)
                .setDelegate(delegate)
                .build();
        PoseLandmarker.PoseLandmarkerOptions options = PoseLandmarker.PoseLandmarkerOptions.builder()
                .setBaseOptions(base)
                .setRunningMode(RunningMode.VIDEO)
                .setNumPoses(1)
                .build();
        return PoseLandmarker.createFromOptions(context, options);
    }

    /**
     * @return the person's landmarks, or null if nobody was found
     */
    public PoseResult detect(Bitmap frame, long timestampMs) {
        // MediaPipe rejects a timestamp that isn't larger than the previous one.
        if (timestampMs <= lastTimestampMs) {
            timestampMs = lastTimestampMs + 1;
        }
        lastTimestampMs = timestampMs;

        long t0 = System.nanoTime();
        MPImage image = new BitmapImageBuilder(frame).build();
        PoseLandmarkerResult result = landmarker.detectForVideo(image, timestampMs);
        lastInferenceMs = (System.nanoTime() - t0) / 1e6;

        if (result.landmarks().isEmpty()) {
            return null;
        }
        List<NormalizedLandmark> points = result.landmarks().get(0);
        PoseResult pose = new PoseResult();
        for (int i = 0; i < PoseResult.NUM_LANDMARKS && i < points.size(); i++) {
            NormalizedLandmark p = points.get(i);
            pose.x[i] = p.x();
            pose.y[i] = p.y();
            pose.visibility[i] = p.visibility().orElse(1f);
        }
        return pose;
    }

    public String getActiveDelegate() {
        return activeDelegate;
    }

    public double getLastInferenceMs() {
        return lastInferenceMs;
    }

    @Override
    public void close() {
        landmarker.close();
    }

    private static int[][] buildConnections() {
        int[][] out = new int[PoseLandmarker.POSE_LANDMARKS.size()][];
        int i = 0;
        for (Connection c : PoseLandmarker.POSE_LANDMARKS) {
            out[i++] = new int[]{c.start(), c.end()};
        }
        return out;
    }
}
