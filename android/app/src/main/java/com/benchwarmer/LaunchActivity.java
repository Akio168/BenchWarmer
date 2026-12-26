package com.benchwarmer;

import com.benchwarmer.ui.Appearance;
import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.data.HomeStats;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.shots.CameraPosition;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.ui.HistoryRows;
import com.benchwarmer.ui.RingView;
import com.benchwarmer.ui.ShotMapView;
import com.benchwarmer.ui.TrendView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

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

    /** Redrawn every time the screen comes back, so a session that just ended is shown. */
    @Override
    protected void onResume() {
        super.onResume();
        boolean demo = getIntent().hasExtra("ui_demo_history");          // made-up sessions, for looking at the design
        stats = new HomeStats(demo ? demoSessions() : HistoryRows.store(this).list(), SESSIONS_IN_CHART);
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        ((TextView) findViewById(R.id.greeting)).setText((hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening"));

        boolean any = stats.sessions > 0;
        findViewById(R.id.historyBlock).setVisibility(any ? View.VISIBLE : View.GONE);
        findViewById(R.id.featuredNumbers).setVisibility(any ? View.VISIBLE : View.GONE);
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

    /** Puts one session in the big card. */
    private void show(SessionRecord r) {
        featured = r;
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
        MaterialButtonToggleGroup theme = findViewById(R.id.themeChoice);
        int saved = Appearance.saved(this);
        theme.check(saved == AppCompatDelegate.MODE_NIGHT_NO ? R.id.themeLight
                : saved == AppCompatDelegate.MODE_NIGHT_YES ? R.id.themeDark : R.id.themeAuto);
        theme.addOnButtonCheckedListener((group, id, checked) -> {        // added after check(), so only taps arrive here
            if (!checked) return;
            group.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            Appearance.choose(this, id == R.id.themeLight ? AppCompatDelegate.MODE_NIGHT_NO
                    : id == R.id.themeDark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        });
        findViewById(R.id.openShots).setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
        findViewById(R.id.openDribble).setOnClickListener(v -> startActivity(new Intent(this, DribbleActivity.class)));
        findViewById(R.id.historyAll).setOnClickListener(v -> startActivity(new Intent(this, HistoryActivity.class)));
        findViewById(R.id.featuredCard).setOnClickListener(v -> {
            if (featured != null) HistoryActivity.openMap(this, featured);
        });
        ((TrendView) findViewById(R.id.trend)).setOnPick(i -> show(stats.trend.get(i)));
        if (savedInstanceState == null) slideIn();
    }
}
