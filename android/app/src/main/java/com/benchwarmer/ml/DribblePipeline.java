package com.benchwarmer.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;

import com.benchwarmer.camera.ClipSaver;
import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.dribble.ColorBallFinder;
import com.benchwarmer.dribble.DribbleCounter;
import com.benchwarmer.dribble.DribbleMode;
import com.benchwarmer.dribble.HandTracker;
import com.benchwarmer.dribble.StarGame;
import com.benchwarmer.dribble.StarGameConfig;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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
        public final DribbleMode mode;
        public final StarGame.Snapshot game;             // null unless the round is a Game round
        public final List<StarGame.Hand> hands;          // display space (mirrored), picture-height units; empty outside Game mode
        public final String poseStatus;                  // "off", "loading", "ready" or "unavailable"
        public final double timeSec;                     // this frame's time, for effects that fade out
        public final double elapsedSec;                  // seconds since the run began (Free mode shows it)

        FrameResult(int w, int h, double bx, double by, double bs, int count, boolean live, double rate, DribbleRound.State state,
                    double secondsLeft, double avg, String hud, DribbleMode mode, StarGame.Snapshot game, List<StarGame.Hand> hands,
                    String poseStatus, double timeSec, double elapsedSec) {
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
            this.mode = mode;
            this.game = game;
            this.hands = hands;
            this.poseStatus = poseStatus;
            this.timeSec = timeSec;
            this.elapsedSec = elapsedSec;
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
    /** What the user asked for with a Start button (mode + length). Read AND cleared in one step with getAndSet. */
    private static final class StartRequest {
        final DribbleMode mode;
        final int seconds;

        StartRequest(DribbleMode mode, int seconds) {
            this.mode = mode;
            this.seconds = seconds;
        }
    }

    private final AtomicReference<StartRequest> pendingStart = new AtomicReference<>();
    private final AtomicBoolean pendingStop = new AtomicBoolean(false);
    // Set by close(). close() must run on the analysis thread after the last frame (CameraSession.shutdown does this), so a plain
    // boolean is enough: process() and close() never run at the same time.
    // volatile because prepareGame() reads it on the UI thread (it is only written on the analysis thread).
    private volatile boolean closed;
    private boolean closeRecorderNextFrame;                 // DONE was reached: keep recording one more frame, then close

    private DetectionLog recorder;
    private boolean recorderFailed;
    private String recorderFile = "";
    private ClipSaver clips;                                // clean pictures; null when off, failed or no round is recorded
    private final FramePacer pacer = new FramePacer(PICTURE_INTERVAL_SEC);

    // ---- Game mode: hands from the pose model ----
    private DribbleMode mode = DribbleMode.TIMED;              // analysis thread: the mode of the round that is running / was last started
    private final StarGameConfig gameConfig = new StarGameConfig();
    private StarGame game;                                      // created on the first frame (needs the picture's aspect)
    private HandTracker handTracker;
    private double gameAspect = -1;
    private volatile int viewWidth, viewHeight;                     // size of the preview on the screen (0 = unknown); set from the UI thread
    private final ExecutorService poseExecutor = Executors.newSingleThreadExecutor();    // MediaPipe lives on this thread only
    private PoseEstimator pose;                                 // created, used and closed on poseExecutor
    private volatile String poseStatus = "off";                 // "off" -> "loading" -> "ready" | "unavailable"
    private Future<PoseResult> poseFuture;                      // analysis thread only: the pose run in progress, or null
    private double poseSubmitT;
    private boolean discardPoseResult;                          // analysis thread only: the run in progress belongs to an old round
    private int lastPoseSubmitFrame = -1000;
    private final FrameConverter poseRotator = new FrameConverter();    // analysis thread only
    private Bitmap poseInput;                                   // pose-owned upright copy of the frame (the camera reuses its bitmaps)
    private Canvas poseInputCanvas;
    private final MovingAverage poseMs = new MovingAverage(0.1);
    private int frameIndex;
    private int poseEvery = 2;
    private double nextThermalCheckT;
    private List<StarGame.Hand> lastHands = Collections.emptyList();

    public DribblePipeline(Context context) {
        this.context = context.getApplicationContext();
        this.modelAsset = findBallModel(this.context);
        if (modelAsset == null) detectorStatus = "no ball model (.tflite) in assets/";
    }

    /**
     * The best ball model in assets/ for the dribble screen: our dribble-only detector (a file with "_dribble_" in its name) if present,
     * else v1 ball+rim, else v2 ball+rim+person, else the stock COCO model (it knows "sports ball"). The ranking is in
     * {@link ModelInfo#dribbleModelRank} (tested).
     */
    private static String findBallModel(Context ctx) {
        String best = null;
        int bestRank = 0;
        try {
            String[] files = ctx.getAssets().list("");
            if (files != null) {
                for (String f : files) {
                    int rank = ModelInfo.dribbleModelRank(f);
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

    /** UI thread: the size of the preview view in pixels. The game plays inside the part of the picture that this view really shows. */
    public void setViewSize(int w, int h) {
        viewWidth = w;
        viewHeight = h;
    }

    /** UI thread: begin the countdown for a TIMED round of {@code seconds}. */
    public void startRound(int seconds) {
        pendingStart.set(new StartRequest(DribbleMode.TIMED, seconds));
    }

    /** UI thread: begin a FREE round (no timer; End/Stop ends it with a summary). */
    public void startFree() {
        pendingStart.set(new StartRequest(DribbleMode.FREE, 0));
    }

    /** UI thread: begin a GAME round (the star game, 60 s). Ignored unless the pose model is ready. */
    public void startGame() {
        if ("ready".equals(poseStatus)) pendingStart.set(new StartRequest(DribbleMode.GAME, (int) gameConfig.roundSeconds));
    }

    /** UI thread: in a running FREE round this ends it (summary); in any other state it abandons the round and goes back to READY. */
    public void stopRound() {
        pendingStop.set(true);
    }

    /** UI thread: load the pose model in the background (call when the player picks Game mode). Safe to call again. */
    public void prepareGame() {
        if (closed || !"off".equals(poseStatus)) return;     // after close() the executor is shut down and would reject the task
        poseStatus = "loading";
        poseExecutor.execute(() -> {
            try {
                pose = PoseEstimator.create(context, true);
                poseStatus = pose == null ? "unavailable" : "ready";
            } catch (Exception e) {
                Log.e(TAG, "Pose model could not start", e);
                poseStatus = "unavailable";
            }
        });
    }

    /** Analysis thread: handle one camera frame. */
    public FrameResult process(Bitmap frame, int rotation, long timestampMs, double fps) {
        double t = timestampMs / 1000.0;
        int uw = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
        int uh = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);

        // After close() the pipeline stays dead: no new detector, no new recorder (nothing would close them).
        if (closed) {
            return new FrameResult(uw, uh, Double.NaN, Double.NaN, Double.NaN, round.count(), false, 0, round.state(), 0,
                    round.averagePerSecond(), "closed", mode, null, Collections.<StarGame.Hand>emptyList(), poseStatus, t, round.elapsed(t));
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
        boolean freeEnded = false;                        // End pressed in a running Free round in THIS frame
        if (pendingStop.getAndSet(false)) {
            round.update(t);                              // bring the state up to date (an End tap in the first frame after the countdown must count)
            if (mode == DribbleMode.FREE && round.state() == DribbleRound.State.RUNNING) {
                round.finish(t);                          // End: keep the count and show the summary
                freeEnded = true;                         // the recorder is closed one frame AFTER this one (see below)
            } else {
                round.reset();
                counter.reset();
                resetGame();
                closeRecorder();
                closeRecorderNextFrame = false;
            }
        }
        StartRequest request = pendingStart.getAndSet(null);
        if (request != null) {
            // Start guard: only begin a new round from READY or DONE. A second tap while the countdown or a round is
            // running is ignored, so a double tap cannot wipe a live count.
            DribbleRound.State s = round.state();
            if (s == DribbleRound.State.READY || s == DribbleRound.State.DONE) {
                counter.reset();
                resetGame();
                mode = request.mode;
                if (mode == DribbleMode.FREE) round.startFree(t);
                else round.start(t, request.seconds);
                closeRecorderNextFrame = false;
                freeEnded = false;                        // a new round replaced the ended one: its recorder must stay open
                openRecorder(uw, uh);
            }
        }
        frameIndex++;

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
        // ---- Game mode: hands from the pose model, then the star game ----
        StarGame.Snapshot gameSnapshot = null;
        DribbleRound.State roundNow = round.state();
        boolean gameRound = mode == DribbleMode.GAME && (roundNow == DribbleRound.State.COUNTDOWN || roundNow == DribbleRound.State.RUNNING
                || roundNow == DribbleRound.State.DONE);
        if (gameRound) {
            double aspect = uw / (double) uh;
            if (game == null || Math.abs(aspect - gameAspect) > 1e-6) {
                gameAspect = aspect;
                gameConfig.seed = System.nanoTime();                // another star sequence every round (tests keep the fixed seed)
                game = new StarGame(gameConfig, aspect);
                applyVisibleWindow(game, uw, uh);
                HandTracker.Config hc = new HandTracker.Config();
                hc.handRadius = gameConfig.handRadius;               // one source for the hand size
                handTracker = new HandTracker(aspect, hc);
            }
            if (roundNow == DribbleRound.State.COUNTDOWN || roundNow == DribbleRound.State.RUNNING) stepPose(frame, rotation, timestampMs, t);
            if (roundNow == DribbleRound.State.RUNNING && before != DribbleRound.State.RUNNING) game.start(t);     // the run began now
            if (roundNow == DribbleRound.State.RUNNING) {
                lastHands = handTracker.hands(t);
                List<StarGame.Event> events = game.update(t, lastHands, counter.isLive(t));
                recordGameEvents(t, events);
            }
            gameSnapshot = game.snapshot(t);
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
        if (freeEnded || (round.state() == DribbleRound.State.DONE && before != DribbleRound.State.DONE)) closeRecorderNextFrame = true;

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
                : (String.format(Locale.US, "ball model %.0f ms, colour %.1f ms%s", inferMs.get(), colourMs.get(),
                        mode == DribbleMode.GAME && "ready".equals(poseStatus) ? String.format(Locale.US, ", pose %.0f ms (every %d)", poseMs.get(), poseEvery) : "")), recorderFile.isEmpty() ? "" : " - REC " + recorderFile + (clips == null ? "" : " (" + clips.savedCount() + " pics)"));
        return new FrameResult(uw, uh, bx, by, bs, round.count(), counter.isLive(t), counter.ratePerSecond(t), round.state(),
                round.secondsLeft(t), round.averagePerSecond(), hud, mode, gameSnapshot, gameRound ? lastHands : Collections.<StarGame.Hand>emptyList(),
                poseStatus, t, round.elapsed(t));
    }

    /**
     * The preview is a centre crop of the 4:3 camera picture (fillCenter): scale = max(viewW/uw, viewH/uh). The game uses only the visible part,
     * in picture-height units. x is mirrored in game space, but the window is symmetric about the centre, so the same numbers apply.
     */
    private void applyVisibleWindow(StarGame g, int uw, int uh) {
        int vw = viewWidth, vh = viewHeight;
        if (vw <= 0 || vh <= 0) return;                             // unknown: the whole picture
        double scale = Math.max(vw / (double) uw, vh / (double) uh);
        double visibleW = vw / scale, visibleH = vh / scale;       // in picture pixels
        double offX = (uw - visibleW) / 2.0, offY = (uh - visibleH) / 2.0;
        g.setWindow(offX / uh, (offX + visibleW) / uh, offY / uh, (offY + visibleH) / uh);
    }

    private void resetGame() {
        game = null;                                               // a fresh game is created when the next Game round runs
        if (handTracker != null) handTracker.reset();
        lastHands = Collections.emptyList();
        // A pose run in progress keeps reading poseInput, so poseFuture stays set (stepPose sees the pose thread as busy);
        // its result is thrown away when it is harvested.
        discardPoseResult = poseFuture != null;
    }

    /** Every 2nd frame (3rd when the phone is very hot): hand the frame to the pose thread, and collect the finished result. Never waits. */
    private void stepPose(Bitmap frame, int rotation, long timestampMs, double t) {
        if (!"ready".equals(poseStatus) || pose == null) return;
        if (poseFuture != null && poseFuture.isDone()) {
            try {
                PoseResult r = poseFuture.get();
                if (r != null && !discardPoseResult) {
                    handTracker.update(poseSubmitT, r);
                    poseMs.add(pose.getLastInferenceMs());
                    final double ps = poseSubmitT;
                    final StarGame.Hand[] now = handTracker.slotted(ps);       // [0] = left wrist, [1] = right wrist, null = not tracked
                    record(() -> recorder.hands(ps, now[0] != null ? now[0].x : Double.NaN, now[0] != null ? now[0].y : Double.NaN,
                            now[1] != null ? now[1].x : Double.NaN, now[1] != null ? now[1].y : Double.NaN));
                }
            } catch (Exception e) {
                Log.e(TAG, "Pose run failed", e);
            }
            poseFuture = null;
            discardPoseResult = false;
        }
        if (t >= nextThermalCheckT) {
            nextThermalCheckT = t + 5.0;
            poseEvery = thermalSevere() ? 3 : 2;
        }
        if (poseFuture == null && frameIndex - lastPoseSubmitFrame >= poseEvery) {
            lastPoseSubmitFrame = frameIndex;
            Bitmap upright = copyUpright(frame, rotation);
            final PoseEstimator p = pose;
            final long ts = timestampMs;
            poseSubmitT = t;
            poseFuture = poseExecutor.submit(() -> p.detect(upright, ts));
        }
    }

    /** The upright picture in a bitmap that only the pose thread uses until its run ends (FrameConverter.rotate returns the camera's own bitmap when rotation is 0). */
    private Bitmap copyUpright(Bitmap frame, int rotation) {
        Bitmap upright = poseRotator.rotate(frame, rotation);
        if (poseInput == null || poseInput.getWidth() != upright.getWidth() || poseInput.getHeight() != upright.getHeight()) {
            poseInput = Bitmap.createBitmap(upright.getWidth(), upright.getHeight(), Bitmap.Config.ARGB_8888);
            poseInputCanvas = new Canvas(poseInput);
        }
        poseInputCanvas.drawBitmap(upright, 0, 0, null);
        return poseInput;
    }

    private boolean thermalSevere() {
        if (Build.VERSION.SDK_INT < 29) return false;                   // getCurrentThermalStatus needs Android 10
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE;
    }

    private void recordGameEvents(double t, List<StarGame.Event> events) {
        for (StarGame.Event e : events) {
            final String kind;
            switch (e.type) {
                case SPAWNED: kind = "spawn"; break;
                case CAUGHT: kind = "caught"; break;
                case CAUGHT_DEAD: kind = "caught-dead"; break;
                default: kind = "missed"; break;
            }
            record(() -> recorder.star(e.t, kind, e.starId, e.x, e.y, e.points));
        }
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
            recorder.setup("mode=" + mode);                       // so a Game recording can be told apart in replay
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
        poseExecutor.execute(() -> {
            if (pose != null) pose.close();
            pose = null;
        });
        poseExecutor.shutdown();
    }
}
