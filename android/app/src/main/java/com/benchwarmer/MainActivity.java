package com.benchwarmer;

import android.content.Context;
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
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.camera.core.ImageProxy;
import androidx.appcompat.widget.PopupMenu;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.core.widget.NestedScrollView;

import com.benchwarmer.camera.CameraSession;
import com.benchwarmer.camera.FpsCounter;
import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.camera.MotionMonitor;
import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.shots.CallText;
import com.benchwarmer.shots.ContestRound;
import com.benchwarmer.ui.ContestSheet;
import com.benchwarmer.ui.HistoryRows;
import com.benchwarmer.ui.SpeechCaller;
import com.benchwarmer.ml.VisionPipeline;
import com.benchwarmer.shots.CameraPosition;
import com.benchwarmer.shots.CourtCalibration;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.data.sync.SyncManager;
import com.benchwarmer.shots.SessionSummary;
import com.benchwarmer.shots.ShotSession;
import com.benchwarmer.ui.OverlayView;
import com.benchwarmer.ui.ScoreView;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.sidesheet.SideSheetDialog;

import java.util.function.IntConsumer;

/**
 * Main screen (landscape): camera preview + live shot tracker (score, MAKE!/MISS, ball trail,
 * locked rim) + detector boxes / optional pose skeleton + benchmark readout.
 *
 * An "Activity" is one screen of an Android app. onCreate() runs when the screen is created.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MainActivity";
    /** Intent extra: this screen runs a 3-point contest instead of a free shooting session. */
    public static final String EXTRA_CONTEST = "contest";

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
    private static final String PREF_BOXES = "show_boxes", PREF_STATS = "show_stats";
    private static final long NOTICE_MS = 4000;
    private static final String START_HINT = "Get the rim in the picture, then tap Start";
    private boolean showStats;                                     // the speed line on the picture (Developer setting)
    private String notice;                                         // a short message shown for a few seconds in the side panel
    private final Runnable clearNotice = () -> {
        notice = null;
        showNoticeText();
    };
    private SideSheetDialog settingsSheet;
    private CameraPosition cameraPosition = CameraPosition.BEHIND;
    private int analysisWidth = 640;
    private static final String PREF_SPEECH = "spoken_results", PREF_COUNTDOWN = "start_countdown_s";
    private static final int[] COUNTDOWNS = {10, 5, 0};           // seconds; 0 = start at once

    private static final String NO_VOICE = "No English voice found. Check the phone's Text-to-speech settings.";
    private SpeechCaller speech;
    private final CallText callText = new CallText();
    private boolean contestMode;                 // opened as a 3-point contest
    private ContestRound contest;                // the round being shot, or null (UI thread only)
    private boolean spokenResults;
    private int countdownSeconds, secondsLeft;                    // secondsLeft > 0: the countdown is running
    private final Runnable countdownTick = this::tickCountdown;

    private boolean sessionRunning;             // between Start and End, as last reported by the pipeline (UI thread only)
    private boolean capturing;                  // framing the calibration picture: the session buttons are hidden
    private boolean uiDemo;                     // look at the design with made-up numbers (adb extra "ui_demo")
    private static final String PREF_COURT_TYPE = "court_type";
    private static final String PREF_CALIBRATION = "court_calibration";
    private static final String PREF_NOTE = "block_note";
    private String blockNote = "";
    private CourtModel.Type courtType = CourtModel.Type.FIBA;
    private CourtCalibration calibration;       // null until the user has calibrated (UI thread only)
    private boolean waitingForSnapshot;         // "Calibrate court" was pressed; the next camera picture goes to the calibration screen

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

    /** The result of the court calibration screen: the four taps (picture pixels) and the court type. */
    private final ActivityResultLauncher<Intent> calibrationLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() == RESULT_FIRST_USER) {            // "Retake" on the calibration screen
                    enterCaptureMode();
                    return;
                }
                if (r.getResultCode() != RESULT_OK || r.getData() == null) return;
                Intent d = r.getData();
                double[] flat = d.getDoubleArrayExtra(CalibrationActivity.RESULT_TAPS);
                if (flat == null || flat.length < 8 || flat.length % 2 != 0) return;
                int[] ids = d.getIntArrayExtra(CalibrationActivity.RESULT_LANDMARKS);          // null = the four key corners
                double ox = d.getDoubleExtra(CalibrationActivity.EXTRA_OFFSET_X, 0), oy = d.getDoubleExtra(CalibrationActivity.EXTRA_OFFSET_Y, 0);
                double[][] taps = new double[flat.length / 2][2];
                for (int i = 0; i < taps.length; i++) {                       // store the taps in STEADY coordinates (camera shake removed)
                    taps[i][0] = flat[2 * i] - ox;
                    taps[i][1] = flat[2 * i + 1] - oy;
                }
                try {
                    courtType = CourtModel.Type.fromName(d.getStringExtra(CalibrationActivity.EXTRA_COURT));
                    setCalibration(CourtCalibration.build(courtType, d.getIntExtra(CalibrationActivity.EXTRA_FRAME_W, 640),
                            d.getIntExtra(CalibrationActivity.EXTRA_FRAME_H, 480), ids, taps));
                    showNotice("Court calibrated");
                } catch (IllegalArgumentException e) {
                    showNotice(e.getMessage());
                }
            });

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
        setContentView(R.layout.activity_main);
        LaunchActivity.backGoesToStartScreen(this);

        // Keep the text and buttons (not the camera picture) out from under the cut-out and any system bar.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.controls), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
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
        contestMode = getIntent() != null && getIntent().hasExtra(EXTRA_CONTEST);
        if (getIntent() != null && getIntent().hasExtra("ui_demo_map")) {        // for looking at the shot map design
            startActivity(new Intent(this, ShotMapActivity.class).putExtra(ShotMapActivity.EXTRA_DEMO, true)
                    .putExtra(ShotMapActivity.EXTRA_SIDEWAYS, true));
        }

        hideSystemBars();
        if (uiDemo) {                                                       // made-up score, to look at the design
            ScoreView score = findViewById(R.id.scoreView);
            score.show(ShotSession.demo());
            score.setVisibility(View.VISIBLE);
        }
        // Where the phone stands + camera resolution (remembered between runs).
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        cameraPosition = CameraPosition.fromTag(prefs.getString(PREF_CAMERA, null));
        analysisWidth = prefs.getInt(PREF_WIDTH, 640);
        pipeline.setCameraPosition(cameraPosition);
        cameraSession.setAnalysisWidth(analysisWidth);
        courtType = CourtModel.Type.fromName(prefs.getString(PREF_COURT_TYPE, null));
        pipeline.setCourtName(courtType.name());
        CourtCalibration saved = CourtCalibration.fromText(prefs.getString(PREF_CALIBRATION, null));
        if (saved != null && saved.frameWidth == analysisWidth) {
            calibration = saved;                                    // same tripod set-up assumed: picture size unchanged
            pipeline.setCalibration(saved);
        }
        if (getIntent() != null && getIntent().hasExtra("ui_demo_calib")) {      // for trying the calibration screen
            calibrationLauncher.launch(new Intent(this, CalibrationActivity.class)
                    .putExtra(CalibrationActivity.EXTRA_DEMO, true).putExtra(CalibrationActivity.EXTRA_COURT, courtType.name()));
        }
        overlayView.setShowBoxes(prefs.getBoolean(PREF_BOXES, false));
        showStats = prefs.getBoolean(PREF_STATS, false);
        findViewById(R.id.cameraChip).setOnClickListener(v -> showSettings());
        showCameraChip();
        showSessionButtons();
        // "Fix last": the app got the last shot wrong. Tap = flip MAKE/MISS, long-press = not a shot.
        Button fixButton = findViewById(R.id.fixButton);
        fixButton.setOnClickListener(v -> pipeline.requestFlipLastShot());
        fixButton.setOnLongClickListener(v -> {
            pipeline.requestDiscardLastShot();
            return true;            // true = "I handled the long press" (no normal click afterwards)
        });
        speech = new SpeechCaller(this, () -> {
            if (spokenResults && !isFinishing()) showNotice(NO_VOICE);
        });
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);     // the volume keys change our sounds
        spokenResults = prefs.getBoolean(PREF_SPEECH, true);
        countdownSeconds = prefs.getInt(PREF_COUNTDOWN, COUNTDOWNS[0]);
        findViewById(R.id.startButton).setOnClickListener(v -> onStartTapped());
        findViewById(R.id.endButton).setOnClickListener(v -> pipeline.requestEnd());
        // Hamburger menu (top left): everything that isn't needed while the ball is flying.
        blockNote = prefs.getString(PREF_NOTE, "");
        pipeline.setBlockNote(blockNote);
        findViewById(R.id.menuButton).setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, v);            // a small dropdown list attached to the button
            menu.inflate(R.menu.main_menu);
            menu.setForceShowIcon(true);                         // PopupMenu hides item icons unless asked
            menu.getMenu().findItem(R.id.menu_fix).setVisible(sessionRunning);       // only what works right now
            menu.getMenu().findItem(R.id.menu_notshot).setVisible(sessionRunning);
            menu.getMenu().findItem(R.id.menu_end).setVisible(sessionRunning);
            menu.setOnMenuItemClickListener(item -> {
                int id = item.getItemId();
                if (id == R.id.menu_home) LaunchActivity.openFrom(this);       // back to the start screen: Shot tracker / Dribble trainer
                else if (id == R.id.menu_fix) pipeline.requestFlipLastShot();
                else if (id == R.id.menu_notshot) pipeline.requestDiscardLastShot();
                else if (id == R.id.menu_end) pipeline.requestEnd();
                else if (id == R.id.menu_history) startActivity(new Intent(this, HistoryActivity.class));
                else if (id == R.id.menu_map) showShotMap();
                else if (id == R.id.menu_calibrate) enterCaptureMode();
                else if (id == R.id.menu_note) showNoteDialog();
                else if (id == R.id.menu_settings) showSettings();
                return true;
            });
            menu.show();
        });
        findViewById(R.id.captureCancel).setOnClickListener(v -> exitCaptureMode());
        findViewById(R.id.captureShutter).setOnClickListener(v -> takeCalibrationPicture());
        if (!prefs.getBoolean(PREF_HINT_FIX, false)) {         // one-time tip: the long-press is easy to miss
            prefs.edit().putBoolean(PREF_HINT_FIX, true).apply();
            showNotice("Tip: tap \"Fix last\" to flip the last verdict, hold it if it was not a shot.");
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

    /** Says the new score, if it changed in this frame, or the result of the session that just ended. */
    private void announce(VisionPipeline.FrameResult result) {
        String sentence = null;
        if (contestMode) {                       // the contest has its own calls: ball number and next spot
            if (result.sessionRunning && contest != null) sentence = contest.update(result.shots.attempts, result.shots.makes);
        } else if (result.sessionEnded && result.historyUpdate != null) {
            sentence = CallText.sessionOver(result.historyUpdate.makes, result.historyUpdate.attempts);
            callText.reset();
        } else if (result.sessionRunning) {
            sentence = callText.update(result.shots.makes, result.shots.attempts, result.shots.streak);
        } else {
            callText.reset();
        }
        if (sentence != null && spokenResults) speech.say(sentence);
    }

    /** Keeps the spot and points on screen; ends the session after the 25th ball and shows the result sheet. */
    private void followContest(VisionPipeline.FrameResult result) {
        if (contest == null) return;
        if (result.sessionEnded) {
            ContestRound finished = contest;
            contest = null;
            showNoticeText();
            if (!isFinishing() && !isDestroyed()) ContestSheet.show(this, finished, true, this::showNoticeText);
            return;
        }
        if (contest.full()) pipeline.requestEnd();
        showNoticeText();
    }

    /** Shown after End. The session is already saved (if it had at least one shot). */
    private void showSessionSummary(SessionRecord r) {
        if (isFinishing() || isDestroyed()) return;       // the user left right after End; the session is already saved
        String text = SessionSummary.headline(r.makes, r.attempts) + "\n\n"
                + SessionSummary.details(r.makes, r.attempts, r.durationSec, r.bestStreak)
                + (r.attempts > 0 ? "\n\nSaved to History." : "");
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Session summary")
                .setMessage(text)
                .setPositiveButton("Done", null);
        if (r.attempts > 0) {
            dialog.setNeutralButton("Shot map", (d, w) -> HistoryActivity.openMap(this, r))
                    .setNegativeButton("History", (d, w) -> startActivity(new Intent(this, HistoryActivity.class)));
        }
        dialog.show();
    }

    /** Start begins the countdown; tapping again while it runs cancels it. */
    private void onStartTapped() {
        if (secondsLeft > 0) {
            cancelCountdown();
        } else if (countdownSeconds == 0) {
            pipeline.requestStart();
        } else {
            secondsLeft = countdownSeconds;
            showCountdown();
            findViewById(R.id.startButton).postDelayed(countdownTick, 1000);
        }
    }

    private void tickCountdown() {
        secondsLeft--;
        if (secondsLeft <= 0) {
            speech.beep(true);
            pipeline.requestStart();
        } else {
            if (secondsLeft <= 3) speech.beep(false);
            findViewById(R.id.startButton).postDelayed(countdownTick, 1000);
        }
        showCountdown();
    }

    private void cancelCountdown() {
        secondsLeft = 0;
        findViewById(R.id.startButton).removeCallbacks(countdownTick);
        showCountdown();
    }

    private void showCountdown() {
        TextView big = findViewById(R.id.countdownText);
        big.setText(String.valueOf(secondsLeft));
        big.setVisibility(secondsLeft > 0 ? View.VISIBLE : View.GONE);
        ((MaterialButton) findViewById(R.id.startButton)).setText(secondsLeft > 0 ? "Cancel" : "Start");
        ((MaterialButton) findViewById(R.id.startButton)).setIconResource(secondsLeft > 0 ? R.drawable.ic_close : R.drawable.ic_play);
        showSessionButtons();
    }

    /** Start before a session, End and "Fix last" during one. */
    private void showSessionButtons() {
        findViewById(R.id.startButton).setVisibility(!sessionRunning && !capturing ? View.VISIBLE : View.GONE);
        findViewById(R.id.endButton).setVisibility(sessionRunning && !capturing ? View.VISIBLE : View.GONE);
        findViewById(R.id.fixButton).setVisibility(sessionRunning && !capturing ? View.VISIBLE : View.GONE);
        findViewById(R.id.scoreView).setVisibility(sessionRunning || uiDemo ? View.VISIBLE : View.GONE);
        showNoticeText();
    }

    /** A short message in the side panel (instead of a pop-up over the picture, which the phone cuts off). */
    private void showNotice(String message) {
        notice = message;
        showNoticeText();
        View v = findViewById(R.id.noticeText);
        v.removeCallbacks(clearNotice);
        v.postDelayed(clearNotice, NOTICE_MS);
    }

    /** The current notice, else the hint while waiting for Start, else nothing. */
    private void showNoticeText() {
        TextView v = findViewById(R.id.noticeText);
        String idle = sessionRunning || capturing ? "" : secondsLeft > 0 ? "Walk to your spot" : START_HINT;
        if (contestMode && !capturing) {
            if (contest != null) idle = contest.status();
            else if (secondsLeft > 0) idle = "Walk to the left corner";
            else if (!sessionRunning) {
                // the spoken ball number is the only way to notice a missed shot from the 3-point line
                idle = "3-point contest\nAim at the hoop, then tap Start" + (spokenResults ? "" : "\nTurn on Spoken results to hear the ball number");
            }
        }
        String text = notice != null ? notice : idle;
        v.setText(text);
        v.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);       // no empty dark box on the picture
    }

    private void showCameraChip() {
        String label = cameraPosition == CameraPosition.BEHIND ? "Behind-side" : cameraPosition == CameraPosition.SIDELINE ? "Sideline" : "Centre";
        ((Button) findViewById(R.id.cameraChip)).setText(label);
    }

    /** Full screen: the status and navigation bars come back with a swipe from the edge. */
    private void hideSystemBars() {
        hideSystemBars(getWindow());
    }

    private static void hideSystemBars(Window window) {
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsetsCompat.Type.systemBars());
    }

    /** Android shows the bars again after a dialog; hide them when this window is back in front. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemBars();
    }

    private SessionRecord latestRecord;          // this session as last saved; null before its first shot

    /** Opens the shot map with the located shots of this session. */
    private void showShotMap() {
        Intent i = new Intent(this, ShotMapActivity.class).putExtra(ShotMapActivity.EXTRA_COURT, courtType.name())
                .putExtra(ShotMapActivity.EXTRA_CALIBRATED, calibration != null).putExtra(ShotMapActivity.EXTRA_DEMO, uiDemo)
                .putExtra(ShotMapActivity.EXTRA_SIDEWAYS, true);
        VisionPipeline.SpotArrays spots = pipeline.shotSpots();
        i.putExtra(ShotMapActivity.EXTRA_XS, spots.xs).putExtra(ShotMapActivity.EXTRA_YS, spots.ys)
                .putExtra(ShotMapActivity.EXTRA_MADE, spots.made).putExtra(ShotMapActivity.EXTRA_SHOTS_TOTAL, spots.shotsTotal);
        if (latestRecord != null) {
            i.putExtra(ShotMapActivity.EXTRA_STARTED, latestRecord.startedAtMillis)
                    .putExtra(ShotMapActivity.EXTRA_MAKES_TOTAL, latestRecord.makes);
        }
        startActivity(i);
    }

    /** Remembers the calibration (or forgets it with null) for the camera pipeline and for the next app start. */
    private void setCalibration(CourtCalibration c) {
        calibration = c;
        pipeline.setCalibration(c);
        pipeline.setCourtName(courtType.name());
        SharedPreferences.Editor e = prefs.edit().putString(PREF_COURT_TYPE, courtType.name());
        if (c == null) e.remove(PREF_CALIBRATION);
        else e.putString(PREF_CALIBRATION, c.toText());
        e.apply();
    }

    /** A calibration only fits ONE tripod set-up: drop it when the camera position or picture size changes. */
    private void clearCalibration() {
        if (calibration != null) {
            setCalibration(null);
            showNotice("Court calibration cleared (camera set-up changed)");
        }
    }

    /** A free-text note for the recording ("20 min centre, bank shots"), saved in the session file. */
    private void showNoteDialog() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setSingleLine(true);
        input.setText(blockNote);
        input.setHint("e.g. centre 20 min, bank + normal shots");
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Block note")
                .setMessage("Written into the next recording lines, so you can tell the files apart later.")
                .setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    blockNote = input.getText().toString().trim();
                    prefs.edit().putString(PREF_NOTE, blockNote).apply();
                    pipeline.setBlockNote(blockNote);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Calibrate: shows the live camera with a round shutter button; the user frames the court and takes the picture when ready. */
    private void enterCaptureMode() {
        findViewById(R.id.captureHint).setVisibility(View.VISIBLE);
        findViewById(R.id.captureBar).setVisibility(View.VISIBLE);
        findViewById(R.id.menuButton).setVisibility(View.GONE);
        findViewById(R.id.cameraChip).setVisibility(View.GONE);
        capturing = true;
        cancelCountdown();
    }

    private void exitCaptureMode() {
        findViewById(R.id.captureHint).setVisibility(View.GONE);
        findViewById(R.id.captureBar).setVisibility(View.GONE);
        findViewById(R.id.menuButton).setVisibility(View.VISIBLE);
        findViewById(R.id.cameraChip).setVisibility(View.VISIBLE);
        capturing = false;
        showSessionButtons();
    }

    /** The shutter was pressed: asks for a frozen picture; when it arrives (next camera frame) the calibration screen opens. */
    private void takeCalibrationPicture() {
        exitCaptureMode();
        waitingForSnapshot = true;
        pipeline.requestFrameSnapshot();
        showNotice("Hold still - capturing the picture…");
    }

    /** Settings in a sheet on the right, so the camera picture stays visible. */
    private void showSettings() {
        if (settingsSheet != null && settingsSheet.isShowing()) return;
        cancelCountdown();                                 // don't start counting behind the sheet
        SideSheetDialog sheet = new SideSheetDialog(this);
        settingsSheet = sheet;
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null);
        sheet.setContentView(content);
        content.findViewById(R.id.settingDone).setOnClickListener(v -> sheet.dismiss());

        MaterialSwitch spoken = content.findViewById(R.id.settingSpeech);
        spoken.setChecked(spokenResults);                  // set the state BEFORE listening, so opening changes nothing
        spoken.setOnCheckedChangeListener((v, on) -> {
            tick(v);
            spokenResults = on;
            prefs.edit().putBoolean(PREF_SPEECH, on).apply();
            if (on) {
                if (speech.canSpeak()) speech.say("Spoken results on");       // lets the user check the volume
                else showNotice(NO_VOICE);
            }
        });
        segments(content, R.id.settingCountdown, new int[]{R.id.countdown10, R.id.countdown5, R.id.countdown0},
                indexOf(COUNTDOWNS, countdownSeconds), i -> {
                    countdownSeconds = COUNTDOWNS[i];
                    prefs.edit().putInt(PREF_COUNTDOWN, countdownSeconds).apply();
                });

        MaterialButtonToggleGroup cam = segments(content, R.id.settingCamera,
                new int[]{R.id.cameraBehind, R.id.cameraSideline, R.id.cameraCentre}, cameraPosition.ordinal(), i -> {
                    if (refuseWhileRunning()) return;
                    cameraPosition = CameraPosition.values()[i];
                    prefs.edit().putString(PREF_CAMERA, cameraPosition.tag()).apply();
                    pipeline.setCameraPosition(cameraPosition);     // starts a new session (score 0/0, new files)
                    clearCalibration();
                    showCameraChip();
                    showCalibrationRow(content);
                });

        content.findViewById(R.id.settingCalibrate).setOnClickListener(v -> {
            sheet.dismiss();
            enterCaptureMode();
        });
        showCalibrationRow(content);
        segments(content, R.id.settingCourt, new int[]{R.id.courtFiba, R.id.courtOld, R.id.courtNba}, courtType.ordinal(), i -> {
            courtType = CourtModel.Type.values()[i];
            if (calibration != null) {                              // same taps, other court lines
                try {
                    setCalibration(calibration.withCourt(courtType));
                } catch (IllegalArgumentException e) {
                    setCalibration(null);
                }
            } else {
                prefs.edit().putString(PREF_COURT_TYPE, courtType.name()).apply();
                pipeline.setCourtName(courtType.name());
            }
            showCalibrationRow(content);
        });

        MaterialButtonToggleGroup res = segments(content, R.id.settingRes, new int[]{R.id.res640, R.id.res1280},
                indexOf(ANALYSIS_WIDTHS, analysisWidth), i -> {
                    if (refuseWhileRunning()) return;
                    analysisWidth = ANALYSIS_WIDTHS[i];
                    prefs.edit().putInt(PREF_WIDTH, analysisWidth).apply();
                    cameraSession.setAnalysisWidth(analysisWidth);
                    cameraSession.start(this, previewView, this::analyzeFrame);   // re-binds the camera with the new size
                    clearCalibration();
                    showCalibrationRow(content);
                });
        MaterialSwitch boxes = content.findViewById(R.id.settingBoxes);
        boxes.setChecked(prefs.getBoolean(PREF_BOXES, false));
        boxes.setOnCheckedChangeListener((v, on) -> {
            tick(v);
            prefs.edit().putBoolean(PREF_BOXES, on).apply();
            overlayView.setShowBoxes(on);
        });
        MaterialSwitch stats = content.findViewById(R.id.settingStats);
        stats.setChecked(showStats);
        stats.setOnCheckedChangeListener((v, on) -> {
            tick(v);
            showStats = on;
            prefs.edit().putBoolean(PREF_STATS, on).apply();
        });

        Button det = content.findViewById(R.id.settingDetector);
        Button pose = content.findViewById(R.id.settingPose);
        det.setText("Detector: " + shortModelName(pipeline.currentDetectorLabel()));
        pose.setText("Pose: " + pipeline.currentPoseLabel());
        det.setOnClickListener(v -> {
            if (refuseWhileRunning()) return;                 // a new model would start a new recording file
            pipeline.cycleDetector();
            det.setText("Detector: " + shortModelName(pipeline.currentDetectorLabel()));
        });
        pose.setOnClickListener(v -> {
            pipeline.cyclePose();
            pose.setText("Pose: " + pipeline.currentPoseLabel());
        });

        View developer = content.findViewById(R.id.developerGroup);
        content.findViewById(R.id.settingDeveloper).setOnClickListener(v ->
                developer.setVisibility(developer.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));
        if ("developer".equals(getIntent().getStringExtra("ui_settings"))) developer.setVisibility(View.VISIBLE);

        // The camera set-up is locked while a session runs.
        setSegmentsEnabled(cam, !sessionRunning);
        setSegmentsEnabled(res, !sessionRunning);
        det.setEnabled(!sessionRunning);
        content.findViewById(R.id.settingLockedNote).setVisibility(sessionRunning ? View.VISIBLE : View.GONE);
        sheet.show();
        if (sheet.getWindow() != null) hideSystemBars(sheet.getWindow());     // a sheet is its own window: hide the bars there too
        if ("developer".equals(getIntent().getStringExtra("ui_settings"))) {
            content.post(() -> ((NestedScrollView) content).fullScroll(View.FOCUS_DOWN));
        }
    }

    /** "yolo26n_320_ballrim_court_v4_int8.tflite [GPU]" → "court_v4 [GPU]"; other names stay as they are. */
    private static String shortModelName(String label) {
        return label.replace("yolo26n_320_ballrim_", "").replace("_int8.tflite", "");
    }

    private static void tick(View v) {
        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
    }

    private void showCalibrationRow(View content) {
        ((Button) content.findViewById(R.id.settingCalibrate))
                .setText(calibration == null ? "Calibrate court · not done" : "Calibrate court · done, redo");
    }

    /**
     * Sets up a segmented control (one of a few choices): shows {@code selected}, then calls {@code onPick} with the
     * position whenever the user picks ANOTHER one. (A toggle group also reports the button being un-checked; ignored.)
     */
    private MaterialButtonToggleGroup segments(View content, int groupId, int[] buttonIds, int selected, IntConsumer onPick) {
        MaterialButtonToggleGroup group = content.findViewById(groupId);
        group.check(buttonIds[selected]);
        group.addOnButtonCheckedListener((g, checkedId, isChecked) -> {
            if (!isChecked) return;
            tick(g);
            for (int i = 0; i < buttonIds.length; i++) if (buttonIds[i] == checkedId) onPick.accept(i);
        });
        return group;
    }

    private static void setSegmentsEnabled(MaterialButtonToggleGroup group, boolean enabled) {
        for (int i = 0; i < group.getChildCount(); i++) group.getChildAt(i).setEnabled(enabled);
    }

    /** A new camera set-up would restart the score in the middle of a session: ask for End first. */
    private boolean refuseWhileRunning() {
        if (sessionRunning) showNotice("End the session first");
        return sessionRunning;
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
        if (intent != null && intent.hasExtra("autostart")) pipeline.requestStart();             // scripted runs: no tap needed
        if (intent != null && intent.hasExtra("ui_settings")) previewView.post(this::showSettings);   // to look at the sheet
        if (intent != null && intent.hasExtra("ui_capture")) previewView.post(this::enterCaptureMode);
        if (intent != null && intent.hasExtra("ui_contest_results")) {            // made-up round, to look at the result sheet
            ContestRound demo = new ContestRound();
            for (int i = 1, made = 0; i <= 23; i++) demo.update(i, i % 3 == 0 ? made : ++made);
            previewView.post(() -> ContestSheet.show(this, demo, false, () -> { }));
        }
        if (intent != null && intent.hasExtra("roi")) pipeline.setForceRoi(true);                 // crop pass every frame (benchmark)
        if (intent != null && intent.hasExtra("persons")) pipeline.setForcePersons(true);      // run the person detector (benchmark)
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
                    : String.format(java.util.Locale.US, "%.0f FPS · %s%s%s", fpsCounter.getFps(), cameraPosition.label(),
                            thermal.equals("OK") ? "" : " · " + thermal,
                            blockNote.isEmpty() ? "" : " · " + blockNote);
            if (++hudFrames % 30 == 0) {
                Log.i("Bench", "Thermal: " + thermalStatus());
            }
            // Save the history here, on the analysis thread: it is off the UI thread, and it also happens if the screen is closing.
            if (result.historyUpdate != null) {
                try {
                    HistoryRows.store(this).save(result.historyUpdate);
                } catch (java.io.IOException e) {
                    Log.e(TAG, "Could not save the session to the history", e);
                }
            }
            // Views may only be changed on the UI thread, so hand the update over to it.
            runOnUiThread(() -> {
                overlayView.setResult(result);
                statusText.setText(hud);
                boolean warm = !thermal.equals("OK") && !thermal.equals("n/a");
                statusText.setVisibility(showStats || showDetails || warm ? View.VISIBLE : View.GONE);
                if (result.sessionRunning && !uiDemo) ((ScoreView) findViewById(R.id.scoreView)).show(result.shots);
                if (result.historyUpdate != null) latestRecord = result.historyUpdate;
                if (sessionRunning != result.sessionRunning) {
                    if (result.sessionRunning) latestRecord = null;          // a new session: nothing saved of it yet
                    sessionRunning = result.sessionRunning;
                    showSessionButtons();
                }
                if (contestMode && result.sessionRunning && contest == null) contest = new ContestRound();
                announce(result);
                if (contestMode) {
                    followContest(result);
                } else if (result.sessionEnded && result.historyUpdate != null) {
                    showSessionSummary(result.historyUpdate);
                    SyncManager.run(this, (error, changed) -> { });      // back up the finished session, if signed in
                }
                if (result.snapshotPath != null && waitingForSnapshot) {
                    waitingForSnapshot = false;
                    calibrationLauncher.launch(new Intent(this, CalibrationActivity.class)
                            .putExtra(CalibrationActivity.EXTRA_IMAGE, result.snapshotPath)
                            .putExtra(CalibrationActivity.EXTRA_COURT, courtType.name())
                            .putExtra(CalibrationActivity.EXTRA_OFFSET_X, result.snapshotOffsetX)
                            .putExtra(CalibrationActivity.EXTRA_OFFSET_Y, result.snapshotOffsetY));
                }
                if (result.userEdit != null) {
                    showNotice(result.userEdit);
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
        cancelCountdown();                      // don't start a session while the screen is away
        motionMonitor.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        speech.close();
        // Close the models on the analysis thread, after any frame that is still running.
        cameraSession.shutdown(pipeline::close);
    }
}
