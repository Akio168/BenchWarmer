package com.benchwarmer;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.ImageProxy;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.camera.CameraSession;
import com.benchwarmer.camera.FpsCounter;
import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.camera.MotionMonitor;
import com.benchwarmer.ml.VisionPipeline;
import com.benchwarmer.shots.CameraPosition;
import com.benchwarmer.shots.SessionSummary;
import com.benchwarmer.shots.ShotSession;
import com.benchwarmer.ui.OverlayView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * Main screen (landscape): camera preview + live shot tracker (score, MAKE!/MISS, ball trail,
 * locked rim) + detector boxes / optional pose skeleton + benchmark readout.
 *
 * An "Activity" is one screen of an Android app. onCreate() runs when the screen is created.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MainActivity";

    private PreviewView previewView;
    private OverlayView overlayView;
    private TextView statusText;
    private CameraSession cameraSession;
    private VisionPipeline pipeline; // created on the analysis thread (model loading is slow)

    private final FpsCounter fpsCounter = new FpsCounter(); // only touched on the analysis thread
    private final FrameConverter frameConverter = new FrameConverter(); // analysis thread only
    private PowerManager powerManager;
    private MotionMonitor motionMonitor;   // gyroscope: is the phone moving too much?
    private long hudFrames = 0; // only touched on the analysis thread
    // Written on the UI thread (tap), read on the analysis thread → "volatile" so the change is seen.
    private volatile boolean showDetails = false;

    // Settings that should survive closing the app (SharedPreferences = a tiny key/value file).
    private static final String PREFS = "benchwarmer";
    private static final String PREF_CAMERA = "camera_position";
    private static final String PREF_WIDTH = "analysis_width";
    /** Camera resolutions the Res button cycles through (frame width in pixels). */
    private static final int[] ANALYSIS_WIDTHS = {640, 1280};
    private static final String PREF_HINT_FIX = "hint_fix_shown";
    private SharedPreferences prefs;
    private CameraPosition cameraPosition = CameraPosition.BEHIND;
    private int analysisWidth = 640;
    private ShotSession.Snapshot lastShots;     // the newest score etc., for the summary (UI thread only)
    private boolean uiDemo;                     // look at the design with made-up numbers (adb extra "ui_demo")

    /*
     * Android 6+ requires asking the user for camera permission at runtime.
     * registerForActivityResult sets up the permission popup; the lambda runs with the answer.
     * It must be created when the Activity is created (here, as a field), not later.
     */
    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    startCamera();
                } else {
                    statusText.setText("Camera permission is needed.\nAllow it in Settings → Apps → BenchWarmer.");
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);

        // Keep the text and buttons out from under the status bar / navigation bar.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        previewView = findViewById(R.id.previewView);
        overlayView = findViewById(R.id.overlayView);
        statusText = findViewById(R.id.statusText);
        cameraSession = new CameraSession(this);
        powerManager = getSystemService(PowerManager.class);
        motionMonitor = new MotionMonitor(this);

        // The pipeline object is cheap to create; the models load lazily on the first frame.
        pipeline = new VisionPipeline(this);
        uiDemo = getIntent() != null && getIntent().hasExtra("ui_demo");
        overlayView.setDemo(uiDemo);

        // Where the phone stands + camera resolution (remembered between runs).
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        cameraPosition = CameraPosition.fromTag(prefs.getString(PREF_CAMERA, null));
        analysisWidth = prefs.getInt(PREF_WIDTH, 640);
        pipeline.setCameraPosition(cameraPosition);
        cameraSession.setAnalysisWidth(analysisWidth);
        // "Fix last": the app got the last shot wrong. Tap = flip MAKE/MISS, long-press = not a shot.
        Button fixButton = findViewById(R.id.fixButton);
        fixButton.setOnClickListener(v -> pipeline.requestFlipLastShot());
        fixButton.setOnLongClickListener(v -> {
            pipeline.requestDiscardLastShot();
            return true;            // true = "I handled the long press" (no normal click afterwards)
        });
        findViewById(R.id.endButton).setOnClickListener(v -> showSessionSummary());
        findViewById(R.id.settingsButton).setOnClickListener(v -> showSettings());
        if (!prefs.getBoolean(PREF_HINT_FIX, false)) {         // one-time tip: the long-press is easy to miss
            prefs.edit().putBoolean(PREF_HINT_FIX, true).apply();
            Toast.makeText(this, "Tip: tap \"Fix last\" to flip the last verdict, hold it if it was not a shot.",
                    Toast.LENGTH_LONG).show();
        }
        // Tap the info box to switch between the short line and the full benchmark details.
        statusText.setOnClickListener(v -> showDetails = !showDetails);
        Log.i("Bench", pipeline.describeOptions());
        applyBenchmarkExtras(getIntent());

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    /** The summary of the session so far, with the choice to start a new one. */
    private void showSessionSummary() {
        ShotSession.Snapshot s = uiDemo ? ShotSession.demo() : lastShots;
        if (s == null) {
            Toast.makeText(this, "No shots yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String text = SessionSummary.headline(s.makes, s.attempts) + "\n\n"
                + SessionSummary.details(s.makes, s.attempts, s.sessionSeconds, s.bestStreak);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Session summary")
                .setMessage(text)
                .setPositiveButton("New session", (d, w) -> pipeline.resetSession())
                .setNegativeButton("Keep shooting", null)
                .show();
    }

    /** Camera position, picture size and the benchmark switches. Each button cycles to the next choice. */
    private void showSettings() {
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null);
        Button cam = content.findViewById(R.id.settingCamera);
        Button res = content.findViewById(R.id.settingRes);
        Button det = content.findViewById(R.id.settingDetector);
        Button pose = content.findViewById(R.id.settingPose);
        Runnable refresh = () -> {
            cam.setText("Camera position: " + cameraPosition.label());
            res.setText("Picture size: " + analysisWidth + " px wide");
            det.setText("Detector: " + pipeline.currentDetectorLabel());
            pose.setText("Pose: " + pipeline.currentPoseLabel());
        };
        refresh.run();
        cam.setOnClickListener(v -> {
            cameraPosition = cameraPosition.next();
            prefs.edit().putString(PREF_CAMERA, cameraPosition.tag()).apply();
            pipeline.setCameraPosition(cameraPosition);     // starts a new session (score 0/0, new files)
            refresh.run();
        });
        res.setOnClickListener(v -> {
            analysisWidth = ANALYSIS_WIDTHS[(indexOf(ANALYSIS_WIDTHS, analysisWidth) + 1) % ANALYSIS_WIDTHS.length];
            prefs.edit().putInt(PREF_WIDTH, analysisWidth).apply();
            cameraSession.setAnalysisWidth(analysisWidth);
            cameraSession.start(this, previewView, this::analyzeFrame);   // re-binds the camera with the new size
            refresh.run();
        });
        det.setOnClickListener(v -> {
            pipeline.cycleDetector();
            refresh.run();
        });
        pose.setOnClickListener(v -> {
            pipeline.cyclePose();
            refresh.run();
        });
        new MaterialAlertDialogBuilder(this)
                .setTitle("Settings")
                .setView(content)
                .setPositiveButton("Close", null)
                .show();
    }

    private static int indexOf(int[] values, int value) {
        for (int i = 0; i < values.length; i++) if (values[i] == value) return i;
        return 0;
    }

    /**
     * Lets a benchmark script choose the settings without tapping, e.g.:
     *   adb shell am start -n com.benchwarmer/.MainActivity --ei detector 2 --ei pose 4
     * (numbers = positions in the lists printed to logcat under the "Bench" tag).
     * An "Intent" is Android's message for starting a screen; "extras" are values attached to it.
     */
    private void applyBenchmarkExtras(Intent intent) {
        if (intent != null && (intent.hasExtra("detector") || intent.hasExtra("pose"))) {
            pipeline.selectOptions(intent.getIntExtra("detector", -1), intent.getIntExtra("pose", -1));
        }
    }

    /** Called instead of onCreate when the app is already open and gets a new Intent. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applyBenchmarkExtras(intent);
    }

    private void startCamera() {
        statusText.setText("Loading models…");
        // "this::analyzeFrame" passes our method as the analyzer: CameraX calls it for every frame.
        cameraSession.start(this, previewView, this::analyzeFrame);
    }

    /**
     * Runs on the background analysis thread for every camera frame.
     * Because the camera uses KEEP_ONLY_LATEST, while this method is busy newer frames simply
     * replace older ones, so the FPS measured here is the real end-to-end pipeline FPS.
     */
    private void analyzeFrame(ImageProxy image) {
        try {
            fpsCounter.onFrame(System.nanoTime());

            long t0 = System.nanoTime();
            Bitmap frame = frameConverter.toRawBitmap(image); // sideways + reused: don't recycle
            int rotation = image.getImageInfo().getRotationDegrees();
            double convertMs = (System.nanoTime() - t0) / 1e6;
            long timestampMs = image.getImageInfo().getTimestamp() / 1_000_000L;

            VisionPipeline.FrameResult result =
                    pipeline.process(frame, rotation, timestampMs, convertMs, fpsCounter.getFps(),
                            motionMonitor.isMoving());

            String thermal = thermalStatus();
            String hud = showDetails
                    ? result.hud + "\nThermal: " + thermal
                    : String.format(java.util.Locale.US, "%.0f FPS · %s%s", fpsCounter.getFps(), cameraPosition.label(),
                            thermal.equals("OK") ? "" : " · " + thermal);
            if (++hudFrames % 30 == 0) {
                Log.i("Bench", "Thermal: " + thermalStatus());
            }
            // Views may only be changed on the UI thread, so hand the update over to it.
            runOnUiThread(() -> {
                overlayView.setResult(result);
                statusText.setText(hud);
                lastShots = result.shots;
                if (result.userEdit != null) {
                    Toast.makeText(this, result.userEdit, Toast.LENGTH_SHORT).show();
                }
            });
        } catch (RuntimeException e) {
            // Log instead of crashing the whole app if one frame goes wrong.
            Log.e(TAG, "Frame analysis failed", e);
        } finally {
            // Always close the frame, or CameraX stops sending new ones.
            image.close();
        }
    }

    /**
     * How hot the phone is, as Android reports it. From "moderate" upward Android slows the
     * CPU/GPU down (throttling), so benchmark numbers taken then are worse than normal.
     * The API exists from Android 10 (API 29); our minSdk is 26, so check the version first.
     */
    private String thermalStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return "n/a";
        }
        switch (powerManager.getCurrentThermalStatus()) {
            case PowerManager.THERMAL_STATUS_NONE: return "OK";
            case PowerManager.THERMAL_STATUS_LIGHT: return "light";
            case PowerManager.THERMAL_STATUS_MODERATE: return "MODERATE (throttling)";
            case PowerManager.THERMAL_STATUS_SEVERE: return "SEVERE (throttling)";
            default: return "CRITICAL (throttling)";
        }
    }

    /** onResume/onPause: Android calls these when the screen becomes visible / goes away. */
    @Override
    protected void onResume() {
        super.onResume();
        motionMonitor.start();      // listen to the gyroscope only while the app is on screen
    }

    @Override
    protected void onPause() {
        motionMonitor.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        // Close the models on the analysis thread, after any frame that is still running.
        cameraSession.shutdown(pipeline::close);
    }
}
