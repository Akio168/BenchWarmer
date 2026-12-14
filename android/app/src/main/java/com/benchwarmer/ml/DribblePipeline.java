package com.benchwarmer.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

import com.benchwarmer.camera.ClipSaver;
import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.dribble.ColorBallFinder;
import com.benchwarmer.dribble.DribbleCounter;
import com.benchwarmer.dribble.FramePacer;
import com.benchwarmer.dribble.DribbleRound;
import com.benchwarmer.shots.DetectionLog;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Everything the dribble screen needs for ONE front-camera frame: the ball detector (the same v1 ball/rim model the shot tracker uses; the rim
 * is ignored), the {@link DribbleCounter}, the {@link DribbleRound} and a recording of the session (for replaying and checking it on the PC).
 *
 * Threading: {@link #process} and {@link #close} run on the camera analysis thread. {@link #startRound} and {@link #stopRound} are called from the
 * UI thread: they only leave a command in an Atomic variable (safe to use from two threads) that process() takes on the next frame.
 */
public final class DribblePipeline {

    private static final String TAG = "DribblePipeline";
    private static final float SCORE_THRESHOLD = 0.30f;      // a big, close ball: a little lower than the shot tracker's 0.35 (what the COUNTER gets)
    /** The detector runs at this lower threshold so the recording also holds weak detections (for studying / retraining); the counter ignores them. */
    private static final float RECORD_THRESHOLD = 0.15f;
    private static final int COLOUR_WIDTH = 160;                // width of the small picture the colour finder works on
    private static final float COLOUR_LEARN_SCORE = 0.60f;      // a YOLO ball this sure teaches the colour finder the ball colour
    /** Use the colour finder as a second ball source (turn off to get the old YOLO-only behaviour). */
    static final boolean USE_COLOUR_FINDER = true;
    /** Clean pictures of the raw frame while a round is on, about 3 per second (for labelling dribble frames and retraining the detector). */
    private static final boolean RECORD_FRAMES = true;
    private static final double PICTURE_INTERVAL_SEC = 0.33;
    private static final float IOU_THRESHOLD = 0.5f;

    /** Immutable result for the screen. Ball position is in UPRIGHT, UNMIRRORED picture pixels. */
    public static final class FrameResult {
        public final int frameWidth, frameHeight;
        public final double ballX, ballY, ballSize;
        public final int count;
        public final boolean live;
        public final double rate;
        public final DribbleRound.State state;
        public final double secondsLeft;
        public final double averagePerSecond;
        public final String hud;

        FrameResult(int w, int h, double bx, double by, double bs, int count, boolean live, double rate, DribbleRound.State state,
                    double secondsLeft, double avg, String hud) {
            this.frameWidth = w;
            this.frameHeight = h;
            this.ballX = bx;
            this.ballY = by;
            this.ballSize = bs;
            this.count = count;
            this.live = live;
            this.rate = rate;
            this.state = state;
            this.secondsLeft = secondsLeft;
            this.averagePerSecond = avg;
            this.hud = hud;
        }
    }

    private final Context context;
    private final String modelAsset;                        // null = no usable model file in assets/
    private YoloDetector detector;                          // created on the first frame, on the analysis thread
    private String detectorStatus = "";
    private final DribbleCounter counter = new DribbleCounter();
    private final ColorBallFinder colourFinder = new ColorBallFinder();   // second ball source: a blurred ball YOLO misses is still orange
    private final FrameSampler sampler = new FrameSampler(COLOUR_WIDTH);
    private final MovingAverage colourMs = new MovingAverage(0.1);
    private final DribbleRound round = new DribbleRound();
    private final MovingAverage inferMs = new MovingAverage(0.1);

    // Commands from the UI thread. An AtomicInteger / AtomicBoolean lets process() read AND clear the value in ONE step
    // (getAndSet). With a plain volatile "read, then clear" a tap that arrives between the two steps would be overwritten and lost.
    private final AtomicInteger pendingStartSeconds = new AtomicInteger(0);   // > 0: the user pressed Start
    private final AtomicBoolean pendingStop = new AtomicBoolean(false);
    // Set by close(). close() must run on the analysis thread after the last frame (CameraSession.shutdown does this), so a plain
    // boolean is enough: process() and close() never run at the same time.
    private boolean closed;
    private boolean closeRecorderNextFrame;                 // DONE was reached: keep recording one more frame, then close

    private DetectionLog recorder;
    private boolean recorderFailed;
    private String recorderFile = "";
    private ClipSaver clips;                                // clean pictures; null when off, failed or no round is recorded
    private final FramePacer pacer = new FramePacer(PICTURE_INTERVAL_SEC);

    public DribblePipeline(Context context) {
        this.context = context.getApplicationContext();
        this.modelAsset = findBallModel(this.context);
        if (modelAsset == null) detectorStatus = "no ball model (.tflite) in assets/";
    }

    /** The best ball model in assets/: our v1 ball+rim, else v2 ball+rim+person, else the stock COCO model (it knows "sports ball"). */
    private static String findBallModel(Context ctx) {
        String best = null;
        int bestRank = 0;
        try {
            String[] files = ctx.getAssets().list("");
            if (files != null) {
                for (String f : files) {
                    if (!f.endsWith(".tflite") || f.contains("_pose_")) continue;
                    int rank = 0;
                    if (f.contains("ballrim") && !f.contains("ballrimperson") && f.contains("_320_")) rank = 3;
                    else if (f.contains("ballrimperson") && f.contains("_320_")) rank = 2;
                    else if (f.contains("yolo26n_320_int8")) rank = 1;
                    if (rank > bestRank) {
                        bestRank = rank;
                        best = f;
                    }
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Can't list assets", e);
        }
        return best;
    }

    /** UI thread: begin the countdown for a round of {@code seconds}. */
    public void startRound(int seconds) {
        pendingStartSeconds.set(seconds);
    }

    /** UI thread: abandon the round and go back to READY. */
    public void stopRound() {
        pendingStop.set(true);
    }

    /** Analysis thread: handle one camera frame. */
    public FrameResult process(Bitmap frame, int rotation, long timestampMs, double fps) {
        double t = timestampMs / 1000.0;
        int uw = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
        int uh = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);

        // After close() the pipeline stays dead: no new detector, no new recorder (nothing would close them).
        if (closed) {
            return new FrameResult(uw, uh, Double.NaN, Double.NaN, Double.NaN, round.count(), false, 0, round.state(), 0,
                    round.averagePerSecond(), "closed");
        }

        if (detector == null && modelAsset != null && detectorStatus.isEmpty()) {
            try {
                detector = YoloDetector.create(context, modelAsset, ModelInfo.inputSizeFromFileName(modelAsset), YoloDetector.Backend.GPU);
                Log.i(TAG, "Ball detector " + modelAsset + " -> " + detector.getActiveAccelerator());
            } catch (Exception e) {
                Log.e(TAG, "Could not load the ball detector", e);
                detectorStatus = "load failed: " + e.getMessage();
            }
        }

        // Start / stop pressed on the screen since the last frame. Stop is handled FIRST, so "Stop then Start" ends as a started
        // round and "Start then Stop" never leaves an empty recording file behind.
        if (pendingStop.getAndSet(false)) {
            round.reset();
            counter.reset();
            closeRecorder();
            closeRecorderNextFrame = false;
        }
        int startSeconds = pendingStartSeconds.getAndSet(0);
        if (startSeconds > 0) {
            // Start guard: only begin a new round from READY or DONE. A second tap while the countdown or a round is
            // running is ignored, so a double tap cannot wipe a live count.
            DribbleRound.State s = round.state();
            if (s == DribbleRound.State.READY || s == DribbleRound.State.DONE) {
                counter.reset();
                round.start(t, startSeconds);
                closeRecorderNextFrame = false;
                openRecorder(uw, uh);
            }
        }

        List<Detection> balls = new ArrayList<>();
        List<Detection> all = Collections.emptyList();
        if (detector != null) {
            try {
                all = detector.detect(frame, rotation, ModelInfo.labelsForFileName(modelAsset), RECORD_THRESHOLD, IOU_THRESHOLD);
                inferMs.add(detector.getLastInferenceMs());
            } catch (Exception e) {
                Log.e(TAG, "Detector failed, turning it off", e);
                detectorStatus = "error: " + e.getMessage();
                detector.close();
                detector = null;
            }
            // Only confident balls reach the counter (so counting is exactly as before); everything >= RECORD_THRESHOLD is recorded.
            for (Detection d : all) {
                if (d.score >= SCORE_THRESHOLD && ("ball".equals(d.label) || "sports ball".equals(d.label))) balls.add(d);
            }
        }

        // Second source: the colour finder. It runs every frame (a few ms) and is RECORDED every frame (class 3 'ballcolor'), but the
        // counter only gets it when YOLO found no confident ball, so a sharp ball still comes from YOLO.
        if (USE_COLOUR_FINDER) {
            long c0 = System.nanoTime();
            int[] px = sampler.grab(frame, rotation);
            int sw = sampler.width(), sh = sampler.height();
            double k = 1.0 / sampler.scale();                      // small-picture pixels -> upright frame pixels
            for (Detection d : balls) {
                if (d.score >= COLOUR_LEARN_SCORE) {
                    colourFinder.learn(px, sw, sh, (float) (d.left / k), (float) (d.top / k), (float) (d.right / k), (float) (d.bottom / k));
                    break;
                }
            }
            Detection blob = colourFinder.find(px, sw, sh);
            if (blob != null) {
                Detection inFrame = new Detection(blob.classId, blob.label, blob.score, (float) (blob.left * k), (float) (blob.top * k),
                        (float) (blob.right * k), (float) (blob.bottom * k));
                if (balls.isEmpty()) balls.add(inFrame);
                all = new ArrayList<>(all);                        // 'all' may be the shared empty list or the detector's list
                all.add(inFrame);
            }
            colourMs.add((System.nanoTime() - c0) / 1e6);
        }

        double bounceTime = counter.update(t, balls);
        DribbleRound.State before = round.state();
        round.update(t);
        if (!Double.isNaN(bounceTime)) {
            round.onBounce(bounceTime);
            record(() -> recorder.bounce(bounceTime));
        }
        if (recorder != null) {
            final List<Detection> toRecord = all;
            final int index = recorder.frames();            // this frame's number in the CSV (read BEFORE writing it)
            record(() -> recorder.frame(t, toRecord, false));
            DribbleRound.State now = round.state();
            boolean roundOn = now == DribbleRound.State.COUNTDOWN || now == DribbleRound.State.RUNNING;
            if (clips != null && pacer.due(t, roundOn)) clips.saveBackground(frame, rotation, index);
        }
        // Close the recording one frame AFTER the round ended, so a bounce confirmed a frame late (the round still counts it)
        // is written too and a PC replay matches the app.
        if (closeRecorderNextFrame) {
            closeRecorder();
            closeRecorderNextFrame = false;
        }
        if (round.state() == DribbleRound.State.DONE && before != DribbleRound.State.DONE) closeRecorderNextFrame = true;

        // The ball to draw: the best one this frame.
        Detection shown = null;
        for (Detection d : balls) if (shown == null || d.score > shown.score) shown = d;
        double bx = Double.NaN, by = Double.NaN, bs = Double.NaN;
        if (shown != null) {
            bx = (shown.left + shown.right) / 2.0;
            by = (shown.top + shown.bottom) / 2.0;
            bs = (shown.width() + shown.height()) / 2.0;
        }
        String hud = String.format(Locale.US, "%.0f FPS - %s%s", fps, detector == null ? (detectorStatus.isEmpty() ? "loading" : detectorStatus)
                : (String.format(Locale.US, "ball model %.0f ms, colour %.1f ms", inferMs.get(), colourMs.get())), recorderFile.isEmpty() ? "" : " - REC " + recorderFile + (clips == null ? "" : " (" + clips.savedCount() + " pics)"));
        return new FrameResult(uw, uh, bx, by, bs, round.count(), counter.isLive(t), counter.ratePerSecond(t), round.state(),
                round.secondsLeft(t), round.averagePerSecond(), hud);
    }

    /** A recorder action that may throw IOException (lambda-friendly). */
    private interface RecorderAction {
        void run() throws IOException;
    }

    private void record(RecorderAction action) {
        if (recorder == null || recorderFailed) return;
        try {
            action.run();
        } catch (IOException e) {
            Log.e(TAG, "Recording failed, turning it off", e);
            recorderFailed = true;
            closeRecorder();
        }
    }

    private void openRecorder(int w, int h) {
        closeRecorder();
        recorderFailed = false;
        try {
            File dir = context.getExternalFilesDir("sessions");
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) throw new IOException("sessions folder not available");
            recorderFile = "dribble_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".csv";
            recorder = new DetectionLog(new BufferedWriter(new FileWriter(new File(dir, recorderFile))), w, h,
                    modelAsset == null ? "none" : modelAsset, "front");
            if (RECORD_FRAMES) {
                try {
                    clips = new ClipSaver(new File(dir, recorderFile.replace(".csv", "_frames")), w, h);
                } catch (IOException e) {
                    Log.e(TAG, "Clean pictures are off (the detections are still recorded)", e);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Could not start the recording", e);
            recorder = null;
            recorderFile = "";
        }
    }

    private void closeRecorder() {
        if (clips != null) {
            clips.close();                                  // finishes the pictures still being written
            clips = null;
        }
        if (recorder == null) return;
        try {
            recorder.close();
        } catch (IOException e) {
            Log.e(TAG, "Closing the recording failed", e);
        }
        recorder = null;
        recorderFile = "";
    }

    /** Analysis thread, after the last frame. */
    public void close() {
        closed = true;
        closeRecorder();
        if (detector != null) detector.close();
        detector = null;
    }
}
