package com.benchwarmer;

import com.benchwarmer.ui.Appearance;
import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.transition.TransitionManager;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.data.HomeStats;
import com.benchwarmer.data.PlayerProfile;
import com.benchwarmer.data.PlayerStore;
import com.benchwarmer.data.WeeklyGoal;
import com.benchwarmer.ui.JerseyView;
import com.benchwarmer.ui.LoadingView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.data.ShotClips;
import com.benchwarmer.shots.CameraPosition;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.ui.HistoryRows;
import com.benchwarmer.ui.RingView;
import com.benchwarmer.ui.ShotMapView;
import com.benchwarmer.ui.ThemeSwitch;
import com.benchwarmer.ui.TrendView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The start screen: choose the shot tracker or the dribble trainer (each opens its own full screen; Back returns here), and see
 * the shooting history: one session in detail, the accuracy trend and the totals.
 */
public class LaunchActivity extends AppCompatActivity {

    /**
     * Goes to the start screen from the shot tracker or the dribble trainer ("Switch mode") and closes the calling screen.
     * CLEAR_TOP: if the start screen is already below us in the stack, go back to that one (and close everything above it)
     * instead of piling up a second copy; SINGLE_TOP: reuse it rather than recreate it. If it is not in the stack (the screen was
     * opened directly, e.g. by adb), a new one is created.
     */
    static void openFrom(Activity from) {
        Intent i = new Intent(from, LaunchActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        from.startActivity(i);
        from.finish();
    }

    /**
     * Makes Back on a mode screen lead to the start screen even when that screen is the first one of the app (task root): without this,
     * Back would leave the app. In the normal case (opened from the start screen) the normal Back is used.
     */
    static void backGoesToStartScreen(AppCompatActivity screen) {
        screen.getOnBackPressedDispatcher().addCallback(screen, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (screen.isTaskRoot()) {
                    openFrom(screen);
                } else {
                    setEnabled(false);                                         // let the normal Back do its job
                    screen.getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    private static final int SESSIONS_IN_CHART = 10;

    private HomeStats stats;                    // what the screen shows now (rebuilt every time it comes back)
    private SessionRecord featured;             // the session in the big card, or null before the first one
    private List<SessionRecord> sessions = new ArrayList<>();    // newest first
    private final ExecutorService pictures = Executors.newSingleThreadExecutor();    // one reader, one picture at a time
    private volatile String wantedPhoto = "";
    private static boolean loadingShown;                         // static: once per app start, not on every rotation or theme change

    /** Redrawn every time the screen comes back, so a session that just ended is shown. */
    @Override
    protected void onResume() {
        super.onResume();
        boolean demo = getIntent().hasExtra("ui_demo_history");          // made-up sessions, for looking at the design
        sessions = demo ? demoSessions() : HistoryRows.store(this).list();          // newest first
        if (getIntent().hasExtra("ui_empty")) sessions = new ArrayList<>();   // screenshots: the page before the first session
        stats = new HomeStats(sessions, SESSIONS_IN_CHART);
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        ((TextView) findViewById(R.id.greeting)).setText((hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening"));

        showPlayer();
        boolean any = stats.sessions > 0;
        findViewById(R.id.historyBlock).setVisibility(any ? View.VISIBLE : View.GONE);
        findViewById(R.id.recentBlock).setVisibility(any ? View.VISIBLE : View.GONE);
        findViewById(R.id.totals).setVisibility(any ? View.VISIBLE : View.GONE);
        findViewById(R.id.totalsTitle).setVisibility(any ? View.VISIBLE : View.GONE);
        findViewById(R.id.featuredNumbers).setVisibility(any ? View.VISIBLE : View.GONE);
        findViewById(R.id.lastTitle).setVisibility(any ? View.VISIBLE : View.GONE);
        if (!any) showRecent();                             // with sessions, show() below fills the list
        if (any) {
            float[] values = new float[stats.trend.size()];
            for (int i = 0; i < values.length; i++) values[i] = (float) stats.trend.get(i).percent();
            ((TrendView) findViewById(R.id.trend)).setValues(values);
            show(stats.trend.get(values.length - 1));
            countUp(findViewById(R.id.totalShots), stats.shots, "");
            countUp(findViewById(R.id.totalPercent), (int) Math.round(stats.percent()), "%");
            countUp(findViewById(R.id.totalStreak), stats.bestStreak, "");
            ((Button) findViewById(R.id.historyAll)).setText(stats.sessions == 1 ? "History (1 session)"
                    : "All " + stats.sessions + " sessions");
        } else {
            featured = null;
            ((ShotMapView) findViewById(R.id.featuredMap)).setData(new CourtModel(CourtModel.Type.FIBA), new ArrayList<>());
            ((TextView) findViewById(R.id.featuredHint)).setText("No sessions yet. Tap Shoot, then Start: your shots land here.");
        }
    }

    /** Up to three of the newest sessions that are NOT in the big card, as rows; tapping one opens its shot map. */
    private void showRecent() {
        ViewGroup list = findViewById(R.id.recentList);
        list.removeAllViews();
        findViewById(R.id.recentTitle).setVisibility(sessions.size() > 1 ? View.VISIBLE : View.GONE);
        for (SessionRecord r : sessions) {
            if (r == featured) continue;                    // already in the big card above
            if (list.getChildCount() == 3) break;
            View row = HistoryRows.row(getLayoutInflater(), list, r);
            row.setOnClickListener(v -> HistoryActivity.openMap(this, r));
            list.addView(row);
        }
    }

    /** The player card (jersey, name, position, height) and the weekly goals under it. */
    private void showPlayer() {
        PlayerProfile p = new PlayerStore(this).load();
        ((JerseyView) findViewById(R.id.jersey)).setNumber(p.number);
        ((TextView) findViewById(R.id.playerTitle)).setText(!p.name.isEmpty() ? p.name : p.isEmpty() ? "Set up your player card" : "Your player card");
        String detail = p.detail();
        ((TextView) findViewById(R.id.playerDetail)).setText(detail.isEmpty() ? "Tap to add your number and position" : detail);
        showGoals(p);
    }

    /** One row per goal of the player's position. The first child of the list is its heading, so rows start at 1. */
    private void showGoals(PlayerProfile p) {
        ViewGroup list = findViewById(R.id.goalList);
        while (list.getChildCount() > 1) list.removeViewAt(1);
        List<WeeklyGoal> goals = WeeklyGoal.forPosition(p.position, sessions, System.currentTimeMillis());
        int reached = 0;
        for (WeeklyGoal g : goals) {
            if (g.reached()) reached++;
            View row = getLayoutInflater().inflate(R.layout.row_goal, list, false);
            ((TextView) row.findViewById(R.id.goalName)).setText(g.label);
            ((TextView) row.findViewById(R.id.goalCount)).setText(g.needsMap ? "needs court setup"
                    : g.reached() ? "done \u2713 " + g.done : g.done + " / " + g.target);
            LinearProgressIndicator bar = row.findViewById(R.id.goalBar);
            bar.setMax(g.target);
            bar.setProgressCompat(Math.min(g.done, g.target), true);                     // true = the bar grows to its value
            TextView tip = row.findViewById(R.id.goalTip);
            tip.setText(g.needsMap ? "Calibrate the court (menu on the shooting screen) so shots are placed on the map. " + g.tip : g.tip);
            row.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                TransitionManager.beginDelayedTransition((ViewGroup) findViewById(R.id.homeContent));   // slide open, not jump
                tip.setVisibility(tip.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
            });
            list.addView(row);
        }
        ((TextView) findViewById(R.id.goalText)).setText(reached == goals.size() ? "All weekly goals reached"
                : reached + " of " + goals.size() + (goals.size() == 1 ? " weekly goal" : " weekly goals") + " reached");
    }

    /** The bottom sheet where the player fills in the card. */
    private void editPlayer() {
        PlayerStore store = new PlayerStore(this);
        store.setAsked();
        PlayerProfile p = store.load();
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        sheet.setContentView(R.layout.dialog_player);
        EditText name = sheet.findViewById(R.id.playerName), number = sheet.findViewById(R.id.playerNumber),
                height = sheet.findViewById(R.id.playerHeight);
        MaterialButtonToggleGroup position = sheet.findViewById(R.id.playerPosition);
        int[] ids = {R.id.positionGuard, R.id.positionWing, R.id.positionBig};       // same order as PlayerProfile.POSITIONS
        name.setText(p.name);
        if (p.number >= 0) number.setText(String.valueOf(p.number));
        if (p.heightCm > 0) height.setText(String.valueOf(p.heightCm));
        for (int i = 0; i < ids.length; i++) if (PlayerProfile.POSITIONS[i].equals(p.position)) position.check(ids[i]);
        sheet.findViewById(R.id.playerSave).setOnClickListener(v -> {
            String chosen = "";
            for (int i = 0; i < ids.length; i++) if (position.getCheckedButtonId() == ids[i]) chosen = PlayerProfile.POSITIONS[i];
            store.save(new PlayerProfile(name.getText().toString(), PlayerProfile.parse(number.getText().toString(), -1),
                    chosen, PlayerProfile.parse(height.getText().toString(), 0)));
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            sheet.dismiss();
            showPlayer();
        });
        sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.show();
    }

    /** The session's own picture on top of its card, read in the background. Sliding along the chart skips the ones passed by. */
    private void showPhoto(SessionRecord r) {
        ImageView photo = findViewById(R.id.featuredPhoto);
        wantedPhoto = r.recording;
        Context app = getApplicationContext();
        pictures.execute(() -> {
            if (!r.recording.equals(wantedPhoto)) return;             // another session was picked meanwhile
            Bitmap still = ShotClips.still(app, r.recording);
            photo.post(() -> {                                        // the old picture stays until now, so nothing jumps
                if (!r.recording.equals(wantedPhoto)) return;
                photo.setImageBitmap(still);
                photo.setVisibility(still == null ? View.GONE : View.VISIBLE);
            });
        });
    }

    @Override
    protected void onDestroy() {
        pictures.shutdown();
        super.onDestroy();
    }

    /** Puts one session in the big card. */
    private void show(SessionRecord r) {
        showPhoto(r);
        featured = r;
        ((TextView) findViewById(R.id.trendCaption)).setText(HistoryRows.date(r) + "  \u00B7  " + r.makes + "/" + r.attempts
                + (r.attempts > 0 ? "  (" + Math.round(100f * r.makes / r.attempts) + "%)" : "") + ". Tap or slide the bars.");
        showRecent();
        boolean newest = r == stats.trend.get(stats.trend.size() - 1);       // the chart runs oldest to newest
        ((TextView) findViewById(R.id.lastTitle)).setText(newest ? "Last session" : "Earlier session");
        ((TextView) findViewById(R.id.featuredDate)).setText(HistoryRows.date(r));
        ((TextView) findViewById(R.id.featuredScore)).setText(r.makes + "/" + r.attempts);
        ((TextView) findViewById(R.id.featuredDetail)).setText(CameraPosition.fromTag(r.camera).label() + " · "
                + HistoryRows.length(r));
        ((RingView) findViewById(R.id.featuredRing)).setPercent(r.percent());
        ShotMapView map = findViewById(R.id.featuredMap);
        map.setData(new CourtModel(CourtModel.Type.fromName(r.court)), HistoryRows.spots(r));
        map.animateShots();
        ((TextView) findViewById(R.id.featuredHint)).setText(r.spots.isEmpty()
                ? "No shot positions: calibrate the court to get a map" : "Tap for the full map and zones");
    }

    private static void countUp(TextView view, int target, String suffix) {
        ValueAnimator a = ValueAnimator.ofInt(0, target);
        a.setDuration(700);
        a.addUpdateListener(v -> view.setText(v.getAnimatedValue() + suffix));
        a.start();
    }

    /** The parts of the page slide up one after the other when the screen is first opened. */
    private void slideIn() {
        ViewGroup content = findViewById(R.id.homeContent);
        float rise = 24 * getResources().getDisplayMetrics().density;
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            child.setAlpha(0f);
            child.setTranslationY(rise);
            child.animate().alpha(1f).translationY(0f).setStartDelay(70L * i).setDuration(320).start();
        }
    }

    private static List<SessionRecord> demoSessions() {
        List<SessionRecord> out = new ArrayList<>();
        long day = 24L * 60 * 60 * 1000, now = System.currentTimeMillis();
        int[][] score = {{34, 50}, {48, 83}, {41, 58}, {12, 30}};
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < score.length; i++) {
            List<SessionRecord.Spot> spots = new ArrayList<>();
            if (i != 2) {                                               // one session without positions, as in real use
                for (int k = 0; k < score[i][1]; k++) {
                    double a = Math.toRadians(-75 + 150 * random.nextDouble()), d = 1.5 + 6 * random.nextDouble();
                    spots.add(new SessionRecord.Spot(d * Math.sin(a), d * Math.cos(a), k < score[i][0]));
                }
            }
            out.add(new SessionRecord(now - i * 2 * day, 840 + 60 * i, score[i][0], score[i][1], 5,
                    i == 1 ? "behind" : "sideline", "FIBA", "", spots));
        }
        return out;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        String uiNight = getIntent().getStringExtra("ui_night");          // screenshots only; the saved choice is not touched
        if (uiNight != null) getDelegate().setLocalNightMode("yes".equals(uiNight) ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_launch);
        Appearance.matchSystemBars(this);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.launchRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        // An Intent is Android's message for "open this screen".
        // Sun / moon switch. It shows what the screen looks like now; a long press goes back to following the phone.
        ThemeSwitch theme = findViewById(R.id.themeSwitch);
        theme.setNight(!getResources().getBoolean(R.bool.light_bars));
        theme.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            boolean toNight = getResources().getBoolean(R.bool.light_bars);
            // change the theme only after the slide: changing it redraws the whole screen
            theme.slideTo(toNight, () -> Appearance.choose(this, toNight ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO));
        });
        theme.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            Toast.makeText(this, "Following the phone's theme", Toast.LENGTH_SHORT).show();
            Appearance.choose(this, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
            return true;
        });
        findViewById(R.id.openShots).setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
        findViewById(R.id.openContest).setOnClickListener(v ->
                startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.EXTRA_CONTEST, true)));
        findViewById(R.id.openDribble).setOnClickListener(v -> startActivity(new Intent(this, DribbleActivity.class)));
        findViewById(R.id.historyAll).setOnClickListener(v -> startActivity(new Intent(this, HistoryActivity.class)));
        findViewById(R.id.featuredCard).setOnClickListener(v -> {
            if (featured != null) HistoryActivity.openMap(this, featured);
        });
        ((TrendView) findViewById(R.id.trend)).setOnPick(i -> show(stats.trend.get(i)));
        findViewById(R.id.playerCard).setOnClickListener(v -> editPlayer());
        if (savedInstanceState == null) slideIn();
        boolean screenshot = getIntent().hasExtra("ui_demo_history") || getIntent().hasExtra("ui_empty");
        // The loading screen lies on top of the page; "ui_no_loading" lets screenshots skip it.
        if (savedInstanceState == null && !loadingShown && !getIntent().hasExtra("ui_no_loading")) {
            loadingShown = true;
            LoadingView loading = new LoadingView(this);
            addContentView(loading, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            Context app = getApplicationContext();
            float aspect = getResources().getDisplayMetrics().widthPixels / (float) getResources().getDisplayMetrics().heightPixels;
            new Thread(() -> {                                         // reading pictures must not block the screen
                Bitmap[] packed = ShotClips.bundledClip(app);
                if (packed != null) {                                      // a hand-picked clip wins
                    loading.post(() -> loading.setClip(packed));
                    return;
                }
                Bitmap[] ready = ShotClips.loadingClip(app);
                if (ready != null) loading.post(() -> loading.setClip(ready));
                Bitmap[] fresh = ShotClips.prepareLoadingClip(app, aspect);          // for next time, after a new session
                if (ready == null) loading.post(() -> loading.setClip(fresh));      // the very first time: late but shown
            }).start();
        }
        if (getIntent().hasExtra("ui_player")) editPlayer();                          // screenshots
        else if (!screenshot && !new PlayerStore(this).wasAsked()) editPlayer();      // offered once, on the first start
        if (getIntent().hasExtra("ui_scroll_end")) {                       // for screenshots: show the bottom of the page
            ScrollView scroll = findViewById(R.id.homeScroll);
            scroll.postDelayed(() -> scroll.fullScroll(View.FOCUS_DOWN), 1500);
        }
    }
}
