package com.benchwarmer;

import android.content.Context;
import android.Manifest;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.camera.core.ImageProxy;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.benchwarmer.camera.CameraSession;
import com.benchwarmer.camera.FpsCounter;
import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.data.GameScoreStore;
import com.benchwarmer.dribble.DribbleMode;
import com.benchwarmer.dribble.DribbleRound;
import com.benchwarmer.ml.DribblePipeline;
import com.benchwarmer.ui.DribbleOverlayView;
import com.google.android.material.button.MaterialButtonToggleGroup;

/**
 * The dribble trainer screen (step 1: the dribble counter). Front camera, mirrored preview, count / timer / rate / live light on top.
 * All the thinking is in DribblePipeline (camera analysis thread); this class only wires the camera, the buttons and the overlay.
 */
public class DribbleActivity extends AppCompatActivity {

    private static final String TAG = "DribbleActivity";
    public static final String EXTRA_MODE = "mode", EXTRA_SECONDS = "seconds";

    private PreviewView previewView;
    private DribbleOverlayView overlayView;
    private TextView statusText;
    private Button startButton, stopButton, homeButton, modeGameButton;
    private MaterialButtonToggleGroup modeGroup, durationGroup;
    private TextView panelTitle, panelHint, ballStatus;
    private View panelView;
    private int roundSeconds = 30;                                // length of the timed round that was started
    private long ballSeenMs;                                      // when the ball was last found, for the "ball in view" line
    private boolean showStats;                                    // the "Show speed line" setting of the shot screen
    private DribbleMode selectedMode = DribbleMode.TIMED;
    private GameScoreStore scoreStore;
    private boolean scoreSubmitted;                       // the finished Game round's score was already stored
    private volatile DribbleRound.State lastState = DribbleRound.State.READY;      // set on the UI thread from every frame result
    private CameraSession cameraSession;
    private DribblePipeline pipeline;
    private final FpsCounter fpsCounter = new FpsCounter();            // analysis thread only
    private final FrameConverter frameConverter = new FrameConverter(); // analysis thread only

    // Android asks the user for the camera permission at runtime; the lambda runs with the answer. Must be created as a field.
    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    startCamera();
                } else {
                    statusText.setText("Camera permission is needed.\nAllow it in Settings > Apps > BenchWarmer.");
                }
            });

    // Note: the screen follows the sensor (portrait and landscape). Rotating the phone recreates this activity, so a running round is lost.
    // That is accepted: the phone is leaned and left in place during a round (android:configChanges would leave the camera rotation stale).
    /** Camera screens are always dark. Asked for here, before the screen gets its colours: asked in onCreate it was too late,
     *  and with the app in light mode the pop-up menu came out white with white words. */
    @Override
    protected void attachBaseContext(Context base) {
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        super.attachBaseContext(base);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_dribble);
        LaunchActivity.backGoesToStartScreen(this);
        // Full screen. The controls keep clear of a notch; the camera picture does not.
        hideSystemBars();
        showStats = getSharedPreferences("benchwarmer", MODE_PRIVATE).getBoolean("show_stats", false);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.dribbleControls), (v, insets) -> {
            // Type masks are bit flags, so "|" combines them.
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            findViewById(R.id.dribbleOverlay).setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        previewView = findViewById(R.id.dribblePreview);
        overlayView = findViewById(R.id.dribbleOverlay);
        statusText = findViewById(R.id.dribbleStatus);
        cameraSession = new CameraSession(this);
        cameraSession.setAnalysisWidth(640);          // the ball is big and close: 640 px is plenty, and faster
        pipeline = new DribblePipeline(this);          // cheap: the model loads on the first frame

        startButton = findViewById(R.id.startRound);
        stopButton = findViewById(R.id.stopRound);
        homeButton = findViewById(R.id.homeButton);
        modeGroup = findViewById(R.id.modeGroup);
        durationGroup = findViewById(R.id.durationGroup);
        modeGameButton = findViewById(R.id.modeGame);
        scoreStore = new GameScoreStore(this);
        panelTitle = findViewById(R.id.panelTitle);
        panelHint = findViewById(R.id.panelHint);
        ballStatus = findViewById(R.id.ballStatus);
        panelView = findViewById(R.id.dribblePanel);
        modeGroup.check(R.id.modeTimed);
        durationGroup.check(R.id.duration30);
        // The listeners are added after the first check() calls, so only the user's taps buzz.
        modeGroup.addOnButtonCheckedListener((group, id, checked) -> {
            if (!checked) return;
            tick(group);
            selectMode(id == R.id.modeFree ? DribbleMode.FREE : id == R.id.modeGame ? DribbleMode.GAME : DribbleMode.TIMED);
        });
        durationGroup.addOnButtonCheckedListener((group, id, checked) -> {
            if (checked) tick(group);
        });
        startButton.setOnClickListener(v -> {
            tick(v);
            if (selectedMode == DribbleMode.TIMED) {
                roundSeconds = durationGroup.getCheckedButtonId() == R.id.duration60 ? 60 : 30;
                overlayView.setRoundSeconds(roundSeconds);
                pipeline.startRound(roundSeconds);
            }
            else if (selectedMode == DribbleMode.FREE) pipeline.startFree();
            else pipeline.startGame();
        });
        stopButton.setOnClickListener(v -> {
            tick(v);
            pipeline.stopRound();
        });
        selectMode(DribbleMode.TIMED);
        // In landscape the controls stand at the right: keep the big texts in the space to their left.
        View panel = findViewById(R.id.dribblePanel);
        panel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            View controls = (View) v.getParent();
            boolean landscape = controls.getWidth() > controls.getHeight();
            overlayView.setReservedRight(landscape ? controls.getWidth() - l : 0);
        });
        if ("portrait".equals(getIntent().getStringExtra("ui_orientation"))) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        if ("game".equals(getIntent().getStringExtra("ui_mode"))) modeGroup.check(R.id.modeGame);
        // The Dribble tab opens this screen with the mode (and length) already chosen.
        String mode = getIntent().getStringExtra(EXTRA_MODE);
        if (getIntent().getIntExtra(EXTRA_SECONDS, 30) == 60) durationGroup.check(R.id.duration60);
        if (DribbleMode.FREE.name().equals(mode)) modeGroup.check(R.id.modeFree);
        else if (DribbleMode.GAME.name().equals(mode)) modeGroup.check(R.id.modeGame);
        // For screenshots from adb (taps are blocked on the test phone): --ez ui_start true presses Start after a few seconds.
        if (getIntent().getBooleanExtra("ui_start", false)) startButton.postDelayed(() -> startButton.performClick(), 6000);
        // The game plays inside the part of the picture the preview shows: tell the pipeline the preview size.
        previewView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> pipeline.setViewSize(r - l, b - t));
        previewView.post(() -> pipeline.setViewSize(previewView.getWidth(), previewView.getHeight()));
        // Home = the start screen. The button is hidden during a countdown or a running round: a stray tap must not end it.
        homeButton.setOnClickListener(v -> LaunchActivity.openFrom(this));

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    /** Switches the screen to a mode: the button labels, which buttons exist, and (for Game) starts loading the pose model. */
    private void selectMode(DribbleMode mode) {
        if (lastState == DribbleRound.State.COUNTDOWN || lastState == DribbleRound.State.RUNNING) return;     // not during a round
        selectedMode = mode;
        overlayView.setSelectedMode(mode);
        durationGroup.setVisibility(mode == DribbleMode.TIMED ? View.VISIBLE : View.GONE);
        stopButton.setText(mode == DribbleMode.FREE ? "End" : "Stop");
        if (mode == DribbleMode.GAME) pipeline.prepareGame();
    }

    /** The words on the card: what the chosen mode is, and whether the ball is being found. */
    private void showPanel(DribblePipeline.FrameResult r, boolean inRound) {
        int words = inRound ? View.GONE : View.VISIBLE;
        panelTitle.setVisibility(words);
        panelHint.setVisibility(words);
        ballStatus.setVisibility(words);
        panelView.setBackgroundResource(inRound ? 0 : R.drawable.bg_panel);       // during a round only the Stop button is left
        if (inRound) return;
        boolean done = r.state == DribbleRound.State.DONE;
        String title, hint;
        if (selectedMode == DribbleMode.GAME) {
            title = "Catch the stars";
            hint = "unavailable".equals(r.poseStatus) ? "Hand tracking is not available on this phone."
                    : !"ready".equals(r.poseStatus) ? "Loading hand tracking..."
                    : "Keep dribbling and touch the stars with either hand. Best " + scoreStore.best();
        } else if (selectedMode == DribbleMode.FREE) {
            title = "Free practice";
            hint = "No clock. Tap End when you are done.";
        } else {
            int seconds = durationGroup.getCheckedButtonId() == R.id.duration60 ? 60 : 30;
            title = "Timed round";
            hint = "Stand about 3 m back so the whole bounce is in view. Best in " + seconds + " s: " + scoreStore.bestTimed(seconds);
        }
        panelTitle.setText(title);
        panelHint.setText(hint);
        startButton.setText(done ? "Go again" : "Start");
        long now = SystemClock.elapsedRealtime();
        if (!Double.isNaN(r.ballX)) ballSeenMs = now;
        boolean seen = ballSeenMs > 0 && now - ballSeenMs < 1000;                 // held for a second so it does not flicker
        ballStatus.setText(seen ? "\u25CF  Ball in view" : "\u25CB  Looking for the ball...");
        ballStatus.setTextColor(seen ? 0xFF4FCB7A : 0xFFA39E92);
    }

    /** A short buzz that confirms a tap. */
    private static void tick(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    /** Before and after a round: the choices and Start. During a round only Stop, so nothing covers the stars. */
    private void showControls(boolean inRound) {
        int idle = inRound ? View.GONE : View.VISIBLE;
        modeGroup.setVisibility(idle);
        durationGroup.setVisibility(!inRound && selectedMode == DribbleMode.TIMED ? View.VISIBLE : View.GONE);
        startButton.setVisibility(idle);
        homeButton.setVisibility(idle);
        stopButton.setVisibility(inRound ? View.VISIBLE : View.GONE);
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsetsCompat.Type.systemBars());
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private void startCamera() {
        statusText.setText("Loading the ball model...");
        cameraSession.start(this, previewView, this::analyzeFrame, true);          // true = front camera
    }

    /** Called by CameraX on the analysis thread for every frame. */
    private void analyzeFrame(ImageProxy image) {
        try {
            fpsCounter.onFrame(System.nanoTime());
            Bitmap frame = frameConverter.toRawBitmap(image);                      // sideways and reused: don't recycle
            int rotation = image.getImageInfo().getRotationDegrees();
            long timestampMs = image.getImageInfo().getTimestamp() / 1_000_000L;
            DribblePipeline.FrameResult result = pipeline.process(frame, rotation, timestampMs, fpsCounter.getFps());
            // Views may only be changed on the UI thread: hand the update over to it.
            runOnUiThread(() -> {
                overlayView.setResult(result);
                // The speed line is for development: shown when switched on in the shot settings, or while the model is not ready.
                boolean showHud = showStats || !result.hud.contains("ball model");
                statusText.setText(result.hud);
                statusText.setVisibility(showHud ? View.VISIBLE : View.GONE);
                lastState = result.state;
                boolean inRound = result.state == DribbleRound.State.COUNTDOWN || result.state == DribbleRound.State.RUNNING;
                showControls(inRound);
                // Start only looks pressable when it can work (the Game needs the hand model loaded).
                startButton.setEnabled(!inRound && (selectedMode != DribbleMode.GAME || "ready".equals(result.poseStatus)));
                showPanel(result, inRound);
                modeGameButton.setEnabled(!"unavailable".equals(result.poseStatus));
                // A new round really started: allow its score to be stored (not reset on the tap, the frame in flight may still be the old DONE).
                if (result.state == DribbleRound.State.COUNTDOWN || result.state == DribbleRound.State.RUNNING) {
                    scoreSubmitted = false;
                    overlayView.setNewBest(false);
                }
                if (result.mode == DribbleMode.GAME && result.state == DribbleRound.State.DONE && result.game != null && !scoreSubmitted) {
                    scoreSubmitted = true;
                    overlayView.setNewBest(scoreStore.submit(result.game.score));
                    overlayView.setBestScore(scoreStore.best());
                    scoreStore.addRound(DribbleMode.GAME.name(), 0, result.game.score);
                }
                if (result.mode == DribbleMode.FREE && result.state == DribbleRound.State.DONE && !scoreSubmitted) {
                    scoreSubmitted = true;
                    if (result.count > 0) scoreStore.addRound(DribbleMode.FREE.name(), 0, result.count);
                }
                if (result.mode == DribbleMode.TIMED && result.state == DribbleRound.State.DONE && !scoreSubmitted) {
                    scoreSubmitted = true;
                    overlayView.setNewBest(scoreStore.submitTimed(roundSeconds, result.count));
                    overlayView.setBestScore(scoreStore.bestTimed(roundSeconds));
                    scoreStore.addRound(DribbleMode.TIMED.name(), roundSeconds, result.count);
                }
            });
        } catch (RuntimeException e) {
            Log.e(TAG, "Frame analysis failed", e);
        } finally {
            image.close();                                                          // always, or CameraX stops sending frames
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cameraSession.shutdown(pipeline::close);          // close the model on the analysis thread, after the last frame
    }
}
