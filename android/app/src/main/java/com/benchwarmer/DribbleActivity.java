package com.benchwarmer;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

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

import com.benchwarmer.camera.CameraSession;
import com.benchwarmer.camera.FpsCounter;
import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.data.GameScoreStore;
import com.benchwarmer.dribble.DribbleMode;
import com.benchwarmer.dribble.DribbleRound;
import com.benchwarmer.ml.DribblePipeline;
import com.benchwarmer.ui.DribbleOverlayView;

/**
 * The dribble trainer screen (step 1: the dribble counter). Front camera, mirrored preview, count / timer / rate / live light on top.
 * All the thinking is in DribblePipeline (camera analysis thread); this class only wires the camera, the buttons and the overlay.
 */
public class DribbleActivity extends AppCompatActivity {

    private static final String TAG = "DribbleActivity";

    private PreviewView previewView;
    private DribbleOverlayView overlayView;
    private TextView statusText;
    private Button start30Button, start60Button;
    private Button modeTimedButton, modeFreeButton, modeGameButton, stopButton;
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
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);   // camera screens are always dark
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_dribble);
        LaunchActivity.backGoesToStartScreen(this);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.dribbleRoot), (v, insets) -> {
            // Type masks are bit flags, so "|" combines them: keep clear of the bars AND of a notch / punch-hole.
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        previewView = findViewById(R.id.dribblePreview);
        overlayView = findViewById(R.id.dribbleOverlay);
        statusText = findViewById(R.id.dribbleStatus);
        cameraSession = new CameraSession(this);
        cameraSession.setAnalysisWidth(640);          // the ball is big and close: 640 px is plenty, and faster
        pipeline = new DribblePipeline(this);          // cheap: the model loads on the first frame

        start30Button = findViewById(R.id.start30);
        start60Button = findViewById(R.id.start60);
        scoreStore = new GameScoreStore(this);
        overlayView.setBestScore(scoreStore.best());
        stopButton = findViewById(R.id.stopRound);
        modeTimedButton = findViewById(R.id.modeTimed);
        modeFreeButton = findViewById(R.id.modeFree);
        modeGameButton = findViewById(R.id.modeGame);
        modeTimedButton.setOnClickListener(v -> selectMode(DribbleMode.TIMED));
        modeFreeButton.setOnClickListener(v -> selectMode(DribbleMode.FREE));
        modeGameButton.setOnClickListener(v -> selectMode(DribbleMode.GAME));
        start30Button.setOnClickListener(v -> {
            if (selectedMode == DribbleMode.TIMED) pipeline.startRound(30);
            else if (selectedMode == DribbleMode.FREE) pipeline.startFree();
            else pipeline.startGame();
        });
        start60Button.setOnClickListener(v -> pipeline.startRound(60));
        stopButton.setOnClickListener(v -> pipeline.stopRound());
        selectMode(DribbleMode.TIMED);
        updateGameButton();
        // The game plays inside the part of the picture the preview shows: tell the pipeline the preview size.
        previewView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> pipeline.setViewSize(r - l, b - t));
        previewView.post(() -> pipeline.setViewSize(previewView.getWidth(), previewView.getHeight()));
        // Home = the start screen. Not during a countdown or a running round: a stray tap must not end it.
        findViewById(R.id.homeButton).setOnClickListener(v -> {
            if (lastState == DribbleRound.State.COUNTDOWN || lastState == DribbleRound.State.RUNNING) {
                Toast.makeText(this, "Stop the round first", Toast.LENGTH_SHORT).show();
            } else {
                LaunchActivity.openFrom(this);
            }
        });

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
        modeTimedButton.setSelected(mode == DribbleMode.TIMED);
        modeFreeButton.setSelected(mode == DribbleMode.FREE);
        modeGameButton.setSelected(mode == DribbleMode.GAME);
        switch (mode) {
            case TIMED:
                start30Button.setText("30 s");
                start60Button.setVisibility(View.VISIBLE);
                stopButton.setText("Stop");
                break;
            case FREE:
                start30Button.setText("Start");
                start60Button.setVisibility(View.GONE);
                stopButton.setText("End");
                break;
            case GAME:
                start30Button.setText("Play");
                start60Button.setVisibility(View.GONE);
                stopButton.setText("Stop");
                pipeline.prepareGame();
                break;
        }
    }

    /** "Game (best N)" when there is a best score, else "Game". */
    private void updateGameButton() {
        int best = scoreStore.best();
        modeGameButton.setText(best > 0 ? "Game (best " + best + ")" : "Game");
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
                statusText.setText(result.hud);
                // The start buttons only look pressable when a new round may begin (the pipeline ignores a Start otherwise).
                lastState = result.state;
                boolean canStart = result.state == DribbleRound.State.READY || result.state == DribbleRound.State.DONE;
                boolean gameReady = "ready".equals(result.poseStatus);
                start30Button.setEnabled(canStart && (selectedMode != DribbleMode.GAME || gameReady));
                start60Button.setEnabled(canStart);
                modeTimedButton.setEnabled(canStart);
                modeFreeButton.setEnabled(canStart);
                modeGameButton.setEnabled(canStart && !"unavailable".equals(result.poseStatus));
                overlayView.setPoseStatus(result.poseStatus);
                // A new round really started: allow its score to be stored (not reset on the tap, the frame in flight may still be the old DONE).
                if (result.state == DribbleRound.State.COUNTDOWN || result.state == DribbleRound.State.RUNNING) {
                    scoreSubmitted = false;
                    overlayView.setNewBest(false);
                }
                if (result.mode == DribbleMode.GAME && result.state == DribbleRound.State.DONE && result.game != null && !scoreSubmitted) {
                    scoreSubmitted = true;
                    overlayView.setNewBest(scoreStore.submit(result.game.score));
                    overlayView.setBestScore(scoreStore.best());
                    updateGameButton();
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
