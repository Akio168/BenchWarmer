package com.benchwarmer.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.util.Log;

import com.benchwarmer.camera.ClipSaver;
import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.shots.CameraPosition;
import com.benchwarmer.shots.CourtCalibration;
import com.benchwarmer.shots.ShotLocator;
import com.benchwarmer.shots.ShotMapStats;
import com.benchwarmer.tracking.CropPlanner;
import com.benchwarmer.tracking.LandmarkSmoother;
import com.benchwarmer.tracking.ShooterTracker;
import com.benchwarmer.shots.DetectionLog;
import com.benchwarmer.shots.ShotDetector;
import com.benchwarmer.shots.ShotEvent;
import com.benchwarmer.shots.ShotSession;
import com.benchwarmer.data.SessionRecord;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runs the YOLO detector (and optionally the pose model) on each frame, feeds the detections
 * into the shot tracker (ShotSession: makes/misses), measures how long each step takes, and
 * lets the user switch model / accelerator live for benchmarking on the real phone.
 *
 * Parallelism: YOLO runs on the CPU and pose (usually) on the GPU, so they don't compete -
 * pose runs on its own thread at the same time as YOLO. A frame then costs roughly
 * max(YOLO, pose) instead of YOLO + pose. All pose calls (create, detect, close) happen on
 * that one pose thread, because MediaPipe's GPU mode is tied to the thread that created it.
 *
 * Threading: process() and close() run on the camera analysis thread. The UI thread only
 * calls cycleDetector()/cyclePose(), which just bump a "requested" counter (volatile = safe to
 * read from another thread); the analysis thread applies the change before the next frame.
 */
public final class VisionPipeline implements AutoCloseable {

    private static final String TAG = "Bench"; // filter logcat with: adb logcat -s Bench
    public static final float SCORE_THRESHOLD = 0.35f;
    public static final float IOU_THRESHOLD = 0.5f;

    /** One detector choice: which .tflite file on which accelerator (asset == null → off). */
    public static final class DetectorOption {
        final String asset;
        final YoloDetector.Backend backend;

        DetectorOption(String asset, YoloDetector.Backend backend) {
            this.asset = asset;
            this.backend = backend;
        }

        @Override
        public String toString() {
            return asset == null ? "off" : asset + " [" + backend + "]";
        }
    }

    /** One pose choice: on/off, GPU or CPU, and run it every frame or every 2nd frame. */
    public static final class PoseOption {
        final boolean enabled, gpu;
        final int everyNFrames;
        final boolean yolo17;                     // the 17-point YOLO pose model on a crop around the shooter (instead of MediaPipe)

        PoseOption(boolean enabled, boolean gpu, int everyNFrames) {
            this(enabled, gpu, everyNFrames, false);
        }

        PoseOption(boolean enabled, boolean gpu, int everyNFrames, boolean yolo17) {
            this.enabled = enabled;
            this.gpu = gpu;
            this.everyNFrames = everyNFrames;
            this.yolo17 = yolo17;
        }

        @Override
        public String toString() {
            if (!enabled) return "off";
            if (yolo17) return "17-point on the shooter, " + (gpu ? "GPU" : "CPU");
            return (gpu ? "GPU" : "CPU") + (everyNFrames == 1 ? ", every frame" : ", every " + everyNFrames + " frames");
        }
    }

    /** Everything the screen needs to draw one processed frame. Immutable → safe to pass to the UI thread. */
    public static final class FrameResult {
        public final int frameWidth, frameHeight;
        public final List<Detection> detections;
        public final PoseResult pose; // null if pose is off or nobody found
        public final String hud;
        public final ShotSession.Snapshot shots;   // score, tracked ball, locked rim
        public final String userEdit;              // message when the user's "fix last shot" was applied in this frame, else null
        public final String snapshotPath;          // the frozen picture saved for the court calibration (when asked for), else null
        public final double snapshotOffsetX, snapshotOffsetY;   // camera shake offset of that picture
        public final boolean sessionRunning;       // between Start and End
        public final boolean sessionEnded;         // true in the one frame where End took effect
        public final SessionRecord historyUpdate;  // the session as it should now be saved (after a shot, a correction or End), else null

        FrameResult(int w, int h, List<Detection> detections, PoseResult pose, String hud,
                    ShotSession.Snapshot shots, String userEdit, String snapshotPath, double snapshotOffsetX,
                    double snapshotOffsetY, boolean sessionRunning, boolean sessionEnded, SessionRecord historyUpdate) {
            this.sessionRunning = sessionRunning;
            this.sessionEnded = sessionEnded;
            this.historyUpdate = historyUpdate;
            this.snapshotPath = snapshotPath;
            this.snapshotOffsetX = snapshotOffsetX;
            this.snapshotOffsetY = snapshotOffsetY;
            this.frameWidth = w;
            this.frameHeight = h;
            this.detections = detections;
            this.pose = pose;
            this.hud = hud;
            this.shots = shots;
            this.userEdit = userEdit;
        }
    }

    private final Context context;
    private final List<DetectorOption> detectorOptions = new ArrayList<>();
    private final List<PoseOption> poseOptions = Arrays.asList(
            new PoseOption(true, true, 1),
            new PoseOption(true, false, 1),
            new PoseOption(true, true, 2),
            new PoseOption(true, false, 2),
            new PoseOption(false, false, 1),
            new PoseOption(true, true, 3),   // index 5 = fastest pose setting (see benchmarks.md)
            new PoseOption(true, false, 3),
            new PoseOption(true, false, 1, true),   // index 7: 17-point YOLO pose on a crop around the shooter, CPU
            new PoseOption(true, true, 1, true));   // index 8: same, GPU first
    /**
     * Shot mode doesn't need pose (attempts are detected from the ball), so it starts OFF:
     * faster and cooler. The Pose button can still turn it on.
     */
    private static final int DEFAULT_POSE_OPTION = 4;

    private volatile int requestedDetector = 0;
    private volatile int requestedPose = 0;
    private int loadedDetector = -1, loadedPose = -1;

    private YoloDetector detector;
    private PoseEstimator pose; // created, used and closed only on poseExecutor

    // The 17-point pose model on a crop around the shooter (PoseOption.yolo17). Created / used / closed on poseExecutor.
    private PoseYoloEstimator poseYolo;
    private String poseYoloAsset;                                  // found in assets/ (a file with "_pose_" in its name)
    private final CropPlanner cropPlanner = new CropPlanner();
    private final LandmarkSmoother poseSmoother = new LandmarkSmoother(poseSmootherConfig());
    private double[] poseBox;                                      // last person box found by the pose model (picture pixels); written on poseExecutor
    private double poseBoxT = Double.NEGATIVE_INFINITY;
    private String poseCropText = "";
    private final MovingAverage poseYoloMs = new MovingAverage(0.1);

    /** Light smoothing for a model that runs every frame (~15 Hz): the delay it adds must stay small. */
    private static LandmarkSmoother.Config poseSmootherConfig() {
        LandmarkSmoother.Config c = new LandmarkSmoother.Config();
        c.minCutoff = 2.5;
        return c;
    }
    private final ExecutorService poseExecutor = Executors.newSingleThreadExecutor();
    private final FrameConverter poseRotator = new FrameConverter(); // used on the pose thread only
    private String detectorStatus = "";
    private PoseResult lastPose;
    private long frameCount = 0;

    // Shot tracking (Phase 3). Used only on the analysis thread; the UI asks for a reset via a flag.
    private final ShotSession shotSession = new ShotSession();
    private volatile boolean resetRequested = false;
    // Start / End buttons. The UI thread only raises a flag; the analysis thread acts on it (getAndSet reads and clears in one step).
    private final AtomicBoolean startRequested = new AtomicBoolean(false);
    private final AtomicBoolean endRequested = new AtomicBoolean(false);
    private boolean sessionRunning;                  // analysis thread: between Start and End
    private long sessionStartedMillis;               // analysis thread: wall clock at Start (identifies the history entry)
    private volatile String courtName = "FIBA";      // CourtModel.Type name, for the history entry

    /**
     * Session recorder: every frame's detections go to a CSV so a court session can be replayed on
     * the PC (ReplayTest). One file per session (new file after Reset or a model switch), in the
     * app's own storage - no permission needed. Fetch them with:
     *   adb pull /sdcard/Android/data/com.benchwarmer/files/sessions
     * ~3 MB per 20 minutes.
     *
     * Next to each CSV (session_X.csv) there is a folder session_X_frames/ with clean JPEG pictures
     * (RECORD_FRAMES): a few seconds around every shot attempt plus about one picture per second
     * otherwise - for labelling shots and for training the v3 detector. Roughly 100-150 MB per 20 minutes
     * (to be verified on court).
     */
    public static final boolean RECORD_SESSIONS = true;
    public static final boolean RECORD_FRAMES = true;
    private DetectionLog recorder;      // null until the first frame of a session (or if it failed)
    private ClipSaver clips;            // clean pictures; null when off or failed
    private String recorderFile = "";
    private boolean recorderFailed;

    // Where the phone stands (set by the UI, written into every recording) and the size of the
    // frames the current session started with. A change of either starts a new session.
    private volatile CameraPosition cameraPosition = CameraPosition.BEHIND;
    private CameraPosition sessionCamera = null;
    private int sessionFrameW = -1, sessionFrameH = -1;

    // "Fix last shot" taps from the UI thread, applied on the analysis thread before the next frame.
    private static final int EDIT_NONE = 0, EDIT_FLIP = 1, EDIT_DISCARD = 2;
    private final AtomicInteger pendingEdit = new AtomicInteger(EDIT_NONE);

    // Shot map: where on the court each shot was taken from. Needs (1) a court calibration and (2) person boxes from the
    // detector (the v2 model has a person class; the current ball/rim model doesn't, so spots stay empty until then).
    private volatile CourtCalibration calibration;
    private volatile boolean snapshotRequested;
    private final ShooterTracker shooterTracker = new ShooterTracker();
    private final Deque<ShotLocator.TimedBox> shooterBoxes = new ArrayDeque<>();   // recent boxes of the shooter (raw frame coordinates)
    private final List<ShotMapStats.Spot> shotSpots = new ArrayList<>();           // one entry per counted shot (null = position unknown)

    // Second detector, only for PEOPLE, run a few times a second. It runs only when someone needs people (a court
    // calibration exists, pose is on, or forcePersons for benchmarking), so the default load is unchanged.
    private static final int PERSON_EVERY_N_FRAMES = 5;                              // about 3 times a second at 15 FPS
    private static final double PERSON_SHOW_SECONDS = 0.6;                           // keep drawing the last boxes this long
    private YoloDetector personDetector;                                             // analysis thread only
    private String personAsset = "";
    private boolean personLoadTried;
    private List<Detection> lastPersons = Collections.emptyList();
    private double lastPersonT = Double.NEGATIVE_INFINITY;
    private final MovingAverage personMs = new MovingAverage(0.1);
    private volatile boolean forcePersons;

    /** For benchmarking (adb extra "persons"): run the person detector even without a calibration. */
    public void setForcePersons(boolean on) {
        forcePersons = on;
    }

    /** UI thread: the court calibration (taps in steady coordinates), or null. Ignored if its frame size differs from the camera's. */
    public void setCalibration(CourtCalibration c) {
        calibration = c;
    }

    /** UI thread: save the next camera frame as a JPEG for the court calibration screen (comes back in FrameResult.snapshotPath). */
    public void requestFrameSnapshot() {
        snapshotRequested = true;
    }

    /** The located shots of this session, as plain arrays for the shot map screen. */
    public static final class SpotArrays {
        public final double[] xs, ys;
        public final boolean[] made;
        public final int shotsTotal;

        SpotArrays(double[] xs, double[] ys, boolean[] made, int shotsTotal) {
            this.xs = xs;
            this.ys = ys;
            this.made = made;
            this.shotsTotal = shotsTotal;
        }
    }

    public SpotArrays shotSpots() {
        synchronized (shotSpots) {
            int n = 0;
            for (ShotMapStats.Spot s : shotSpots) if (s != null) n++;
            double[] xs = new double[n], ys = new double[n];
            boolean[] made = new boolean[n];
            int i = 0;
            for (ShotMapStats.Spot s : shotSpots) {
                if (s == null) continue;
                xs[i] = s.x;
                ys[i] = s.y;
                made[i++] = s.made;
            }
            return new SpotArrays(xs, ys, made, shotSpots.size());
        }
    }

    private final MovingAverage detPreMs = new MovingAverage(0.1);
    private final MovingAverage detInferMs = new MovingAverage(0.1);
    private final MovingAverage detPostMs = new MovingAverage(0.1);
    private final MovingAverage poseMs = new MovingAverage(0.1);
    private final MovingAverage convertMs = new MovingAverage(0.1);
    private final MovingAverage totalMs = new MovingAverage(0.1);

    public VisionPipeline(Context context) {
        this.context = context.getApplicationContext();
        shotSession.setCounting(false);             // nothing is counted or recorded until the Start button
        // Every .tflite file found in assets/ becomes a choice, once on GPU and once on CPU.
        List<String> models = new ArrayList<>();
        try {
            String[] files = this.context.getAssets().list("");
            if (files != null) {
                for (String f : files) {
                    if (!f.endsWith(".tflite")) continue;
                    if (f.contains("_pose_")) {                          // pose models are not ball/rim detectors
                        if (poseYoloAsset == null || f.contains("_256_") && f.contains("int8")) poseYoloAsset = f;
                        continue;
                    }
                    if (!ModelInfo.isShotDetectorCandidate(f)) continue; // the dribble-only detector is for the dribble screen only
                    models.add(f);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Can't list assets", e);
        }
        Collections.sort(models);
        for (String m : models) {
            detectorOptions.add(new DetectorOption(m, YoloDetector.Backend.GPU));
            detectorOptions.add(new DetectorOption(m, YoloDetector.Backend.CPU));
        }
        detectorOptions.add(new DetectorOption(null, null));
        // Start with the fastest setting from docs/benchmarks.md (2026-11-10): yolo26n INT8 with
        // the GPU backend (runs as GPU+CPU), plus pose on the GPU every 3rd frame → ~15 FPS.
        // The MAIN detector (every frame) finds the ball and the rim: prefer v1 (ball, rim only), because v2 (ball, rim, person)
        // misses more balls (ball recall 0.65 vs 0.76). People are found by a second detector a few times a second (see
        // personDetector). If only v2 exists it becomes the main detector; else the stock COCO model.
        requestedDetector = findDetectorExcluding("yolo26n_320_ballrim", "ballrimperson", YoloDetector.Backend.GPU);
        if (requestedDetector < 0) requestedDetector = findDetector("yolo26n_320_ballrimperson", YoloDetector.Backend.GPU);
        if (requestedDetector < 0) requestedDetector = findDetector("yolo26n_320_int8", YoloDetector.Backend.GPU);
        if (requestedDetector < 0) requestedDetector = findDetector("int8", YoloDetector.Backend.GPU);
        if (requestedDetector < 0) requestedDetector = 0;
        requestedPose = DEFAULT_POSE_OPTION;
        if (models.isEmpty()) {
            detectorStatus = "no .tflite in assets/ – see ml/notebooks/00_export_stock_yolo.ipynb";
        }
    }

    /**
     * Picks a setting by number (used for scripted benchmarks over adb, see MainActivity).
     * Out-of-range numbers are ignored. Takes effect on the next frame.
     */
    public void selectOptions(int detectorIndex, int poseIndex) {
        if (detectorIndex >= 0 && detectorIndex < detectorOptions.size()) requestedDetector = detectorIndex;
        if (poseIndex >= 0 && poseIndex < poseOptions.size()) requestedPose = poseIndex;
    }

    /** The detector setting in use (or about to be), as text for the settings dialog. */
    public String currentDetectorLabel() {
        return detectorOptions.isEmpty() ? "none" : detectorOptions.get(requestedDetector % detectorOptions.size()).toString();
    }

    /** The pose setting in use (or about to be), as text for the settings dialog. */
    public String currentPoseLabel() {
        return poseOptions.get(requestedPose % poseOptions.size()).toString();
    }

    /** Lists the numbered choices, for the log. */
    public String describeOptions() {
        StringBuilder sb = new StringBuilder("Detector options:");
        for (int i = 0; i < detectorOptions.size(); i++) sb.append(" ").append(i).append("=").append(detectorOptions.get(i));
        sb.append(" | Pose options:");
        for (int i = 0; i < poseOptions.size(); i++) sb.append(" ").append(i).append("=").append(poseOptions.get(i));
        return sb.toString();
    }

    /** Index of the first detector option whose file name contains {@code namepart}, or -1. */
    private int findDetector(String namePart, YoloDetector.Backend backend) {
        for (int i = 0; i < detectorOptions.size(); i++) {
            DetectorOption o = detectorOptions.get(i);
            if (o.asset != null && o.asset.contains(namePart) && o.backend == backend) return i;
        }
        return -1;
    }

    /** Like {@link #findDetector}, but the file name must NOT contain {@code exclude} ("ballrim" also matches "ballrimperson"). */
    private int findDetectorExcluding(String namePart, String exclude, YoloDetector.Backend backend) {
        for (int i = 0; i < detectorOptions.size(); i++) {
            DetectorOption o = detectorOptions.get(i);
            if (o.asset != null && o.asset.contains(namePart) && !o.asset.contains(exclude) && o.backend == backend) return i;
        }
        return -1;
    }

    /** Called from the UI thread (button tap). Takes effect on the next frame. */
    public void cycleDetector() {
        // The full list (GPU and CPU for every file) stays for adb benchmarks and the person detector; the button only
        // steps through our own ball+rim models on the GPU. Without any of those, it steps through everything.
        int size = detectorOptions.size();
        for (int step = 1; step <= size; step++) {
            int i = (requestedDetector + step) % size;
            DetectorOption o = detectorOptions.get(i);
            if (o.asset != null && o.backend == YoloDetector.Backend.GPU && ModelInfo.isMenuDetector(o.asset)) {
                requestedDetector = i;
                return;
            }
        }
        requestedDetector = (requestedDetector + 1) % size;
    }

    /** UI thread: Start button. Score 0/0, counting and recording on, from the next frame. */
    public void requestStart() {
        startRequested.set(true);
    }

    /** UI thread: End button. The session is finished, saved to the history and counting stops. */
    public void requestEnd() {
        endRequested.set(true);
    }

    /** UI thread: the court lines in use, stored with each history entry so its shot map is drawn the same way. */
    public void setCourtName(String name) {
        courtName = name;
    }

    /** Called from the UI thread (Reset button): start a new shooting session on the next frame. */
    public void resetSession() {
        resetRequested = true;
    }

    private volatile String blockNote = "";
    private String writtenNote;                          // analysis thread: the note already in the current file
    private String writtenSetup;                         // analysis thread: the #setup line already in the current file

    /** UI thread: a free-text note for the recordings ("20 min centre, bank shots"); written into the CSV as a #note line. */
    public void setBlockNote(String note) {
        blockNote = note == null ? "" : note.trim();
    }

    /** UI thread: where the phone stands. A change starts a new session (score 0/0, new files). */
    public void setCameraPosition(CameraPosition position) {
        cameraPosition = position;
    }

    /** UI thread: the app got the last shot wrong - flip MAKE and MISS. Applied on the next frame. */
    public void requestFlipLastShot() {
        pendingEdit.set(EDIT_FLIP);
    }

    /** UI thread: the last "shot" was not a shot at all - take it out of the score. */
    public void requestDiscardLastShot() {
        pendingEdit.set(EDIT_DISCARD);
    }

    /** Called from the UI thread (button tap). Takes effect on the next frame. */
    public void cyclePose() {
        requestedPose = (requestedPose + 1) % poseOptions.size();
    }

    /**
     * Runs the models on one upright frame.
     *
     * @param convertMillis how long converting the camera image to a Bitmap took (for the HUD)
     * @param analysisFps   frames per second the analysis thread is managing (end-to-end)
     * @param cameraMoving  phone moving too much (gyroscope) → shot counting paused
     */
    public FrameResult process(Bitmap frame, int rotation, long timestampMs, double convertMillis,
                               double analysisFps, boolean cameraMoving) {
        long start = System.nanoTime();
        applyRequestedOptions();
        convertMs.add(convertMillis);

        // Start pose on its own thread first, so it runs while YOLO runs below.
        PoseOption poseOpt = poseOptions.get(loadedPose);
        Future<PoseResult> poseFuture = null;
        final double tSec = timestampMs / 1000.0;
        if (poseYolo != null) {
            poseFuture = submitYoloPose(frame, rotation, tSec);
        } else if (pose != null && frameCount % poseOpt.everyNFrames == 0) {
            final PoseEstimator p = pose; // lambdas may only use "final" local variables
            // Pose needs an upright picture; rotate it here on the pose thread, in parallel with YOLO.
            poseFuture = poseExecutor.submit(() -> p.detect(poseRotator.rotate(frame, rotation), timestampMs));
        }

        List<Detection> detections = Collections.emptyList();
        if (detector != null) {
            try {
                String[] labels = ModelInfo.labelsForFileName(detectorOptions.get(loadedDetector).asset);
                detections = detector.detect(frame, rotation, labels, SCORE_THRESHOLD, IOU_THRESHOLD);
                detPreMs.add(detector.getLastPreprocessMs());
                detInferMs.add(detector.getLastInferenceMs());
                detPostMs.add(detector.getLastPostprocessMs());
            } catch (Exception e) {
                Log.e(TAG, "Detector failed, turning it off", e);
                detectorStatus = "error: " + e.getMessage();
                detector.close();
                detector = null;
            }
        }

        detections = addRoiBalls(frame, rotation, detections);

        // People: from the main model if it has a person class, otherwise from the second detector (a few times a second).
        boolean mainHasPersons = false;
        if (loadedDetector >= 0 && detectorOptions.get(loadedDetector).asset != null) {
            for (String l : ModelInfo.labelsForFileName(detectorOptions.get(loadedDetector).asset)) mainHasPersons |= "person".equals(l);
        }
        double nowSec = timestampMs / 1000.0;
        boolean needPersons = calibration != null || forcePersons || (loadedPose >= 0 && poseOptions.get(loadedPose).enabled);
        List<Detection> displayDetections = detections;                  // what is drawn: main + the last person boxes
        boolean personsActive = mainHasPersons;
        if (!mainHasPersons && needPersons) {
            ensurePersonDetector();
            if (personDetector != null) {
                personsActive = true;
                if (frameCount % PERSON_EVERY_N_FRAMES == 0) {
                    try {
                        List<Detection> found = personDetector.detect(frame, rotation, ModelInfo.labelsForFileName(personAsset),
                                SCORE_THRESHOLD, IOU_THRESHOLD);
                        List<Detection> onlyPersons = new ArrayList<>();
                        for (Detection d : found) if ("person".equals(d.label)) onlyPersons.add(d);
                        lastPersons = onlyPersons;
                        lastPersonT = nowSec;
                        personMs.add(personDetector.getLastInferenceMs());
                        List<Detection> merged = new ArrayList<>(detections);        // this frame's persons also go to the tracker and the recording
                        merged.addAll(onlyPersons);
                        detections = merged;
                    } catch (Exception e) {
                        Log.e(TAG, "Person detector failed, turning it off", e);
                        personDetector.close();
                        personDetector = null;
                    }
                }
                displayDetections = detections;
                if (nowSec - lastPersonT < PERSON_SHOW_SECONDS && frameCount % PERSON_EVERY_N_FRAMES != 0) {
                    List<Detection> shown = new ArrayList<>(detections);
                    shown.addAll(lastPersons);
                    displayDetections = shown;
                }
            }
        }

        // Wait for pose to finish (it must be done before the frame Bitmap is reused).
        if (poseFuture != null) {
            try {
                PoseResult raw = poseFuture.get();
                if (poseYolo != null) {
                    lastPose = poseSmoother.update(tSec, raw);          // keeps the skeleton on screen briefly when a frame finds nobody
                    poseMs.add(poseYolo.getLastInferenceMs());
                } else {
                    lastPose = raw;
                    poseMs.add(pose.getLastInferenceMs());
                }
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Pose failed", e);
            }
        }
        frameCount++;

        // Shot tracking: same ShotSession class the real-video replay test checks.
        int uprightW = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
        int uprightH = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);
        // A new session starts when the user presses Reset, changes the camera position, or the frame
        // size changes (resolution switch): score back to 0/0 and a fresh set of recording files.
        CameraPosition camera = cameraPosition;
        boolean newSession = resetRequested || camera != sessionCamera
                || uprightW != sessionFrameW || uprightH != sessionFrameH;
        resetRequested = false;
        SessionRecord historyUpdate = null;
        boolean sessionEnded = false;
        if (newSession) {
            if (sessionRunning) {                     // the screen blocks these changes while running; if one slips through, save first
                historyUpdate = buildRecord();
                sessionEnded = true;
                stopSession();
            }
            if (uprightW != sessionFrameW) shotSession.setFrameWidth(uprightW);   // tracker settings are in 640-px units
            shotSession.reset();
            shotSession.setCameraPosition(camera);   // the make/miss model uses it as an input
            shooterTracker.reset();
            shooterBoxes.clear();
            lastPersons = Collections.emptyList();
            synchronized (shotSpots) {
                shotSpots.clear();
            }
            closeRecorder();                        // the next frame starts a new file
            sessionCamera = camera;
            sessionFrameW = uprightW;
            sessionFrameH = uprightH;
            Log.i(TAG, "New shot session: camera=" + camera.tag() + ", frames " + uprightW + "x" + uprightH);
        }
        if (startRequested.getAndSet(false) && !sessionRunning) {
            shotSession.startSession();
            synchronized (shotSpots) {
                shotSpots.clear();
            }
            closeRecorder();                        // the next frame starts a new recording file for this session
            recorderFile = "";
            sessionStartedMillis = System.currentTimeMillis();
            sessionRunning = true;
            Log.i(TAG, "Shot session started");
        }
        if (endRequested.getAndSet(false) && sessionRunning) {
            historyUpdate = buildRecord();
            sessionEnded = true;
            stopSession();
            Log.i(TAG, "Shot session ended: " + shotSession.makes() + "/" + shotSession.attempts());
        }
        String userEdit = applyPendingEdit();
        double t = timestampMs / 1000.0;
        ShotEvent shot = shotSession.update(t, detections, cameraMoving);
        ShotEvent dropped = shotSession.takeDropped();        // an attempt the ball-size or throw check rejected (only goes into the recording)
        if (shot != null) {
            Log.i(TAG, "Shot: " + shot + "  → " + shotSession.makes() + "/" + shotSession.attempts());
        }
        ShotSession.Snapshot snapshot = shotSession.snapshot();
        if (personsActive) trackShooter(t, detections, snapshot);
        if (shot != null) addShotSpot(shot, uprightW, uprightH);
        if (sessionRunning) {
            record(frame, rotation, t, detections, cameraMoving, shot, dropped,
                    snapshot.phase != ShotDetector.Phase.IDLE, uprightW, uprightH);
            if (shot != null || userEdit != null) historyUpdate = buildRecord();   // saved after every shot: a crash loses nothing
        }
        String snapshotPath = null;
        double snapOffX = 0, snapOffY = 0;
        if (snapshotRequested) {                      // a frozen picture for the court calibration
            snapshotRequested = false;
            snapshotPath = saveUprightJpeg(frame, rotation);
            snapOffX = shotSession.cameraOffsetX();
            snapOffY = shotSession.cameraOffsetY();
        }

        totalMs.add((System.nanoTime() - start) / 1e6 + convertMillis);
        String hud = buildHud(uprightW, uprightH, analysisFps);
        if (frameCount % 30 == 0) {
            Log.i(TAG, hud.replace("\n", " | "));
        }
        return new FrameResult(uprightW, uprightH, displayDetections,
                pose != null ? lastPose : null, hud, snapshot, userEdit, snapshotPath, snapOffX, snapOffY,
                sessionRunning, sessionEnded, historyUpdate);
    }

    /**
     * Loads the person detector once. Preference: our v2 model at 256 px (person mAP50 0.956, about half the time of 320),
     * then v2 at 320, then the stock COCO model (it also detects people, but costs ~70 ms per run on this phone).
     */
    private void ensurePersonDetector() {
        if (personDetector != null || personLoadTried) return;
        personLoadTried = true;
        String best = null;
        int bestRank = -1;                                  // 3 = v2 256, 2 = v2 320, 1 = stock COCO
        for (DetectorOption o : detectorOptions) {
            if (o.asset == null || o.backend != YoloDetector.Backend.CPU) continue;
            int rank = o.asset.contains("ballrimperson") ? (o.asset.contains("_256_") ? 3 : 2)
                    : (o.asset.contains("yolo26n_320_int8") && !o.asset.contains("ballrim") ? 1 : -1);
            if (rank > bestRank) {
                bestRank = rank;
                best = o.asset;
            }
        }
        if (best == null) {
            Log.w(TAG, "No person detector in assets/ (need a ballrimperson or stock COCO model)");
            return;
        }
        try {
            personDetector = YoloDetector.create(context, best, ModelInfo.inputSizeFromFileName(best), YoloDetector.Backend.CPU);
            personAsset = best;
            Log.i(TAG, "Person detector: " + best + " → " + personDetector.getActiveAccelerator());
        } catch (Exception e) {
            Log.e(TAG, "Could not load the person detector " + best, e);
        }
    }

    // Closer look at the ball (centre camera): the same ball detector on a native-resolution crop around the rim.
    private static final int ROI_IDLE_EVERY_N_FRAMES = 3;                 // between shots, look closer only every 3rd frame
    private volatile boolean roiForce;                                    // adb extra "roi": also on other cameras / without a rim (benchmark)
    private int roiRuns;
    private final MovingAverage roiMs = new MovingAverage(0.1);

    /** For benchmarking (adb extra "roi"): run the crop pass every frame, even without a locked rim or on other cameras. */
    public void setForceRoi(boolean on) {
        roiForce = on;
    }

    /**
     * Centre camera: from half court the ball is ~3 px in the shrunk 320 picture. While a shot is in progress (every frame) and
     * otherwise every 3rd frame, run the ball detector again on a native-resolution crop around the rim and add the balls it finds.
     * Measured offline (docs/roi_test_2026-12-06.md): ball seen in 56 % instead of 34 % of the flight frames.
     */
    private List<Detection> addRoiBalls(Bitmap frame, int rotation, List<Detection> detections) {
        if (detector == null || (cameraPosition != CameraPosition.CENTER && !roiForce)) return detections;
        int uw = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
        int uh = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);
        Detection rim = shotSession.liveRim();
        double scale = uw / 1280.0;                                       // the crop sizes below were found on 1280-px pictures
        double cx, cy, w, h;
        if (rim != null) {
            double rw = rim.right - rim.left;
            w = Math.min(uw, Math.max(320 * scale, 8 * rw));
            h = Math.min(uh, 0.75 * w);
            cx = (rim.left + rim.right) / 2.0;
            cy = (rim.top + rim.bottom) / 2.0 + 0.35 * h;                 // a bit below the rim: the ball falls through the net
        } else if (roiForce) {
            w = Math.min(uw, 400 * scale);
            h = Math.min(uh, 0.75 * w);
            cx = uw / 2.0;
            cy = uh / 2.0;
        } else {
            return detections;
        }
        boolean shotActive = shotSession.phase() != ShotDetector.Phase.IDLE;
        if (!roiForce && !shotActive && frameCount % ROI_IDLE_EVERY_N_FRAMES != 0) return detections;
        int x0 = (int) Math.max(0, Math.min(uw - w, cx - w / 2));
        int y0 = (int) Math.max(0, Math.min(uh - h, cy - h / 2));
        try {
            String[] labels = ModelInfo.labelsForFileName(detectorOptions.get(loadedDetector).asset);
            List<Detection> crop = detector.detectCrop(frame, rotation, x0, y0, (int) w, (int) h, labels, SCORE_THRESHOLD, IOU_THRESHOLD);
            roiRuns++;
            roiMs.add(detector.getLastInferenceMs());
            List<Detection> merged = new ArrayList<>(detections);
            for (Detection d : crop) if ("ball".equals(d.label) || "sports ball".equals(d.label)) merged.add(d);
            return merged;
        } catch (Exception e) {
            Log.e(TAG, "Crop pass failed", e);
            return detections;
        }
    }

    /** Opens the 17-point pose model on the pose thread (nothing happens if no "_pose_" file is in assets/). */
    private void openPoseYolo(PoseOption opt) {
        final String asset = poseYoloAsset;
        if (asset == null) {
            Log.w(TAG, "No 17-point pose model in assets/ (need e.g. yolo26n_256_pose_int8.tflite, see ml/notebooks/06_export_pose)");
            return;
        }
        poseYolo = onPoseThread(() -> PoseYoloEstimator.create(context, asset, ModelInfo.inputSizeFromFileName(asset), opt.gpu));
        poseSmoother.reset();
        cropPlanner.reset();
        poseBox = null;
        poseBoxT = Double.NEGATIVE_INFINITY;
        if (poseYolo != null) Log.i(TAG, "17-point pose: " + asset + " → " + poseYolo.getActiveAccelerator());
    }

    private void closePoseYolo() {
        final PoseYoloEstimator old = poseYolo;
        poseYolo = null;
        if (old != null) onPoseThread(() -> {
            old.close();
            return null;
        });
    }

    /**
     * Starts the 17-point pose model for this frame on the pose thread, so it runs in parallel with the ball/rim detector.
     * The crop follows the shooter: around the box the pose model itself found a moment ago; else around the shooter box
     * from the person detector; else the whole picture (fine for a player close to the camera).
     */
    private Future<PoseResult> submitYoloPose(Bitmap frame, int rotation, double tSec) {
        final int uw = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
        final int uh = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);
        Detection seed = null;
        double[] pb = poseBox;
        if (pb != null && tSec - poseBoxT < 0.6) {
            seed = new Detection(2, "person", 1f, (float) pb[0], (float) pb[1], (float) pb[2], (float) pb[3]);
        } else {
            ShotLocator.TimedBox tb = shooterBoxes.peekLast();
            if (tb != null && tSec - tb.t < 1.5) {
                seed = new Detection(2, "person", 1f, (float) tb.left, (float) tb.top, (float) tb.right, (float) tb.bottom);
            }
        }
        int x = 0, y = 0, w = uw, h = uh;
        if (seed != null) {
            CropPlanner.Crop c = cropPlanner.plan(seed, uw, uh);
            x = c.x;
            y = c.y;
            w = c.w;
            h = c.h;
        } else {
            cropPlanner.reset();
        }
        final int cx = x, cy = y, cw = w, ch = h;
        poseCropText = cw + "x" + ch + (seed == null ? " (whole picture)" : "");
        final PoseYoloEstimator est = poseYolo;
        return poseExecutor.submit(() -> {
            PoseYoloParser.Person person = est.estimate(frame, rotation, cx, cy, cw, ch);
            if (person == null) return null;
            poseBox = PoseConvert.boxInPicture(person, est.inputSize(), cx, cy, cw, ch);
            poseBoxT = tSec;
            return PoseConvert.toPoseResult(person, est.inputSize(), cx, cy, cw, ch, uw, uh);
        });
    }

    /** Follows the people in the picture and remembers the shooter's recent boxes. */
    private void trackShooter(double t, List<Detection> detections, ShotSession.Snapshot snapshot) {
        List<Detection> persons = new ArrayList<>();
        for (Detection d : detections) if ("person".equals(d.label)) persons.add(d);
        if (persons.isEmpty() && shooterBoxes.isEmpty()) return;                    // no person detector: nothing to do
        Detection box = shooterTracker.update(t, persons, snapshot.ball);
        if (box != null) shooterBoxes.addLast(new ShotLocator.TimedBox(t, box.left, box.top, box.right, box.bottom));
        while (!shooterBoxes.isEmpty() && shooterBoxes.getFirst().t < t - 4.0) shooterBoxes.removeFirst();
    }

    /** Works out where the finished shot was taken from (if calibrated and the shooter was seen) and remembers it. */
    private void addShotSpot(ShotEvent shot, int frameW, int frameH) {
        ShotMapStats.Spot spot = null;
        CourtCalibration cal = calibration;
        if (cal != null && cal.frameWidth == frameW && cal.frameHeight == frameH) {
            List<ShotLocator.TimedBox> boxes = new ArrayList<>(shooterBoxes);
            double[] p = ShotLocator.locate(boxes, shot.attemptTime - ShotLocator.RELEASE_BEFORE_ATTEMPT, frameW, frameH, cal,
                    shotSession.cameraOffsetX(), shotSession.cameraOffsetY());
            if (p != null) {
                spot = new ShotMapStats.Spot(p[0], p[1], shot.made);
                if (recorder != null) {
                    try {
                        recorder.shotPosition(shot.attemptTime, p[0], p[1]);
                    } catch (IOException e) {
                        Log.e(TAG, "Could not write the shot position", e);
                    }
                }
            }
        }
        synchronized (shotSpots) {
            shotSpots.add(spot);
        }
    }

    /** Writes the upright camera frame to the cache folder as a JPEG; returns its path, or null if that failed. */
    private String saveUprightJpeg(Bitmap frame, int rotation) {
        try {
            int w = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
            int h = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);
            Bitmap upright = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Matrix m = new Matrix();
            FrameConverter.setUprightMatrix(m, rotation, frame.getWidth(), frame.getHeight());
            new Canvas(upright).drawBitmap(frame, m, null);
            File file = new File(context.getCacheDir(), "calibration_frame.jpg");
            try (java.io.OutputStream out = new java.io.BufferedOutputStream(new java.io.FileOutputStream(file))) {
                upright.compress(Bitmap.CompressFormat.JPEG, 92, out);
            }
            upright.recycle();
            return file.getAbsolutePath();
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Could not save the calibration picture", e);
            return null;
        }
    }

    /** Stops counting and closes the recording. The score stays on the screen until the next Start. */
    private void stopSession() {
        sessionRunning = false;
        shotSession.setCounting(false);
        closeRecorder();
    }

    /** The running session as a history entry. */
    private SessionRecord buildRecord() {
        ShotSession.Snapshot s = shotSession.snapshot();
        List<SessionRecord.Spot> spots = new ArrayList<>();
        synchronized (shotSpots) {
            for (ShotMapStats.Spot spot : shotSpots) {
                if (spot != null) spots.add(new SessionRecord.Spot(spot.x, spot.y, spot.made));
            }
        }
        return new SessionRecord(sessionStartedMillis, s.sessionSeconds, s.makes, s.attempts, s.bestStreak,
                sessionCamera.tag(), courtName, recorderFile, spots, System.currentTimeMillis());
    }

    /** Applies the user's "fix last shot" tap, if any. Returns a message for the screen, or null. */
    private String applyPendingEdit() {
        int edit = pendingEdit.getAndSet(EDIT_NONE);
        if (edit == EDIT_NONE) return null;
        if (!sessionRunning) return "Start a session first";       // after End the recording is closed: a change would not be saved
        if (edit == EDIT_FLIP) {
            ShotEvent fixed = shotSession.flipLastShot();
            if (fixed == null) return "No shot to fix yet";
            synchronized (shotSpots) {
                int last = shotSpots.size() - 1;
                if (last >= 0 && shotSpots.get(last) != null) {
                    shotSpots.set(last, new ShotMapStats.Spot(shotSpots.get(last).x, shotSpots.get(last).y, fixed.made));
                }
            }
            logLabel(fixed.attemptTime, fixed.made ? DetectionLog.Label.MAKE : DetectionLog.Label.MISS);
            return "Last shot corrected → " + (fixed.made ? "MAKE" : "MISS");
        }
        ShotEvent removed = shotSession.discardLastShot();
        if (removed == null) return "No shot to remove";
        synchronized (shotSpots) {
            if (!shotSpots.isEmpty()) shotSpots.remove(shotSpots.size() - 1);
        }
        logLabel(removed.attemptTime, DetectionLog.Label.NOSHOT);
        return "Last shot removed (not a shot)";
    }

    private void logLabel(double attemptTime, DetectionLog.Label label) {
        if (recorder == null) return;
        try {
            recorder.label(attemptTime, label);
        } catch (IOException e) {
            Log.e(TAG, "Could not write the label", e);
        }
    }

    /** (Re)loads models if the user tapped a button since the last frame. */
    private void applyRequestedOptions() {
        int det = requestedDetector;
        if (det != loadedDetector) {
            closeRecorder();                        // new model → new recording file
            if (detector != null) {
                detector.close();
                detector = null;
            }
            DetectorOption opt = detectorOptions.get(det);
            if (opt.asset != null) {
                try {
                    detector = YoloDetector.create(context, opt.asset,
                            ModelInfo.inputSizeFromFileName(opt.asset), opt.backend);
                    detectorStatus = "";
                    Log.i(TAG, "Loaded " + opt + " → active: " + detector.getActiveAccelerator());
                } catch (Exception e) {
                    Log.e(TAG, "Failed to load " + opt, e);
                    detectorStatus = "load failed: " + e.getMessage();
                }
            } else if (!detectorStatus.startsWith("no .tflite")) {
                detectorStatus = "";
            }
            loadedDetector = det;
            detPreMs.reset();
            detInferMs.reset();
            detPostMs.reset();
            totalMs.reset();
        }

        int p = requestedPose;
        if (p != loadedPose) {
            PoseOption opt = poseOptions.get(p);
            closePoseYolo();                                  // re-opened below if the new option needs it
            boolean needNewModel = loadedPose < 0 || pose == null || opt.yolo17
                    || poseOptions.get(loadedPose).gpu != opt.gpu || !opt.enabled;
            if (needNewModel && pose != null) {
                final PoseEstimator old = pose;
                onPoseThread(() -> {
                    old.close();
                    return null;
                });
                pose = null;
            }
            if (opt.enabled && opt.yolo17) openPoseYolo(opt);
            if (opt.enabled && !opt.yolo17 && pose == null) {
                pose = onPoseThread(() -> PoseEstimator.create(context, opt.gpu));
                if (pose != null) {
                    Log.i(TAG, "Pose " + opt + " → active: " + pose.getActiveDelegate());
                }
            }
            lastPose = null;
            loadedPose = p;
            poseMs.reset();
            totalMs.reset();
        }
    }

    private String buildHud(int frameW, int frameH, double analysisFps) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "Pipeline: %.1f FPS  (%d×%d)  total %.1f ms\n",
                analysisFps, frameW, frameH, totalMs.get()));
        DetectorOption d = detectorOptions.get(loadedDetector);
        if (detector != null) {
            sb.append(String.format(Locale.US, "YOLO %s [%s]\n  infer %.1f ms  pre %.1f  post %.1f\n",
                    d.asset, detector.getActiveAccelerator(),
                    detInferMs.get(), detPreMs.get(), detPostMs.get()));
        } else {
            sb.append("YOLO: ").append(detectorStatus.isEmpty() ? "off" : detectorStatus).append('\n');
        }
        PoseOption p = poseOptions.get(loadedPose);
        if (poseYolo != null) {
            sb.append(String.format(Locale.US, "Pose 17-point [%s]  %.1f ms  crop %s", poseYolo.getActiveAccelerator(),
                    poseMs.get(), poseCropText));
        } else if (pose != null) {
            sb.append(String.format(Locale.US, "Pose [%s]%s  %.1f ms",
                    pose.getActiveDelegate(),
                    p.everyNFrames == 1 ? "" : " every " + p.everyNFrames, poseMs.get()));
        } else {
            sb.append("Pose: off");
        }
        sb.append(String.format(Locale.US, "\nBitmap convert %.1f ms", convertMs.get()));
        if (recorder != null) {
            sb.append(String.format(Locale.US, "\nREC %s (%d frames)", recorderFile, recorder.frames()));
        } else if (recorderFailed) {
            sb.append("\nREC failed (see logcat)");
        }
        if (clips != null) {
            sb.append("\nPICS ").append(clips.stats());
        }
        if (roiRuns > 0) {
            sb.append(String.format(Locale.US, "\nCrop pass: %d runs, %.1f ms each", roiRuns, roiMs.get()));
        }
        if (personDetector != null) {
            sb.append(String.format(Locale.US, "\nPersons: %s every %d frames, %.1f ms", personAsset, PERSON_EVERY_N_FRAMES, personMs.get()));
        }
        if (sessionCamera != null) {
            sb.append("\nCamera: ").append(sessionCamera.label());
        }
        return sb.toString();
    }

    /**
     * Writes this frame to the session recording (detections CSV + clean pictures), opening new
     * files at the start of a session.
     *
     * @param shotActive true while the shot detector follows an attempt (the pictures around it are kept)
     */
    private void record(Bitmap frame, int rotation, double t, List<Detection> detections, boolean cameraMoving,
                        ShotEvent shot, ShotEvent dropped, boolean shotActive, int frameW, int frameH) {
        if (!RECORD_SESSIONS || recorderFailed) return;
        try {
            if (recorder == null) {
                // getExternalFilesDir = the app's private folder on shared storage
                // (/sdcard/Android/data/com.benchwarmer/files/...): no permission, adb can pull it.
                File dir = context.getExternalFilesDir("sessions");
                if (dir == null) throw new IOException("shared storage not available");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("can't create " + dir);
                String base = "session_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                recorderFile = base + ".csv";
                File file = new File(dir, recorderFile);
                DetectorOption opt = detectorOptions.get(loadedDetector);
                recorder = new DetectionLog(new BufferedWriter(new FileWriter(file)), frameW, frameH,
                        opt.asset == null ? "none" : opt.asset, sessionCamera.tag());
                Log.i(TAG, "Recording session to " + file.getAbsolutePath());
                if (RECORD_FRAMES) {
                    try {
                        clips = new ClipSaver(new File(dir, base + "_frames"), frameW, frameH);
                    } catch (IOException e) {
                        Log.e(TAG, "Clean pictures are off (the detections are still recorded)", e);
                    }
                }
            }
            String setup = "pose=" + (loadedPose >= 0 ? poseOptions.get(loadedPose) : "off")
                    + ",person_detector=" + (personDetector != null ? personAsset : "off")
                    + ",calibrated=" + (calibration != null);
            if (!setup.equals(writtenSetup)) {
                recorder.setup(setup.replace(", ", " "));          // option names contain commas, which would split the field
                writtenSetup = setup;
            }
            String note = blockNote;
            if (!note.equals(writtenNote == null ? "" : writtenNote) || (writtenNote == null && !note.isEmpty())) {
                recorder.note(note);
                writtenNote = note;
            }
            int index = recorder.frames();          // this frame's number in the CSV (read BEFORE writing it)
            recorder.frame(t, detections, cameraMoving);
            if (shot != null) recorder.shot(shot);
            if (dropped != null) recorder.dropped(dropped.attemptTime, "not a shot");
            if (clips != null) clips.onFrame(frame, rotation, index, t, shotActive);
        } catch (IOException e) {
            Log.e(TAG, "Session recording failed, turning it off", e);
            recorderFailed = true;
            closeRecorder();
        }
    }

    private void closeRecorder() {
        writtenNote = null;
        writtenSetup = null;
        if (clips != null) {
            clips.close();                          // finishes the pictures still being written
            clips = null;
        }
        if (recorder == null) return;
        try {
            recorder.close();                       // also flushes the last frames to disk
            Log.i(TAG, "Saved " + recorderFile + " (" + recorder.frames() + " frames)");
        } catch (IOException e) {
            Log.e(TAG, "Closing the session recording failed", e);
        }
        recorder = null;
    }

    /** Runs a task on the pose thread and waits for its result (null if it failed). */
    private <T> T onPoseThread(Callable<T> task) {
        try {
            return poseExecutor.submit(task).get();
        } catch (ExecutionException | InterruptedException e) {
            Log.e(TAG, "Pose thread task failed", e);
            return null;
        }
    }

    @Override
    public void close() {
        closeRecorder();
        if (detector != null) detector.close();
        detector = null;
        if (personDetector != null) personDetector.close();
        personDetector = null;
        closePoseYolo();
        final PoseEstimator p = pose;
        pose = null;
        if (p != null) {
            poseExecutor.execute(p::close);
        }
        poseExecutor.shutdown();
    }
}
