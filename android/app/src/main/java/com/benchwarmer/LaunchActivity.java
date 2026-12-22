package com.benchwarmer;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.data.GameScoreStore;
import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.ui.HistoryRows;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The start screen: choose the shot tracker or the dribble trainer (each opens its own full screen; Back returns here), and see
 * the last shooting sessions with their shot maps.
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

    private static final int SESSIONS_ON_START_SCREEN = 3;

    /** Redrawn every time the screen comes back, so a session that just ended is listed. */
    @Override
    protected void onResume() {
        super.onResume();
        boolean demo = getIntent().hasExtra("ui_demo_history");          // made-up sessions, for looking at the design
        List<SessionRecord> all = demo ? demoSessions() : HistoryRows.store(this).list();
        int shots = 0, makes = 0;
        for (SessionRecord r : all) {
            shots += r.attempts;
            makes += r.makes;
        }
        ((TextView) findViewById(R.id.historyTotals)).setText(all.isEmpty()
                ? "No sessions yet. Open the Shot tracker and tap Start."
                : String.format(Locale.US, "%d %s · %d shots · %.0f%% made", all.size(), all.size() == 1 ? "session" : "sessions",
                        shots, shots == 0 ? 0 : 100.0 * makes / shots));
        ViewGroup rows = findViewById(R.id.historyRows);
        rows.removeAllViews();
        for (int i = 0; i < Math.min(all.size(), SESSIONS_ON_START_SCREEN); i++) {
            SessionRecord r = all.get(i);
            View row = HistoryRows.row(getLayoutInflater(), rows, r);
            row.setOnClickListener(v -> HistoryActivity.openMap(this, r));
            rows.addView(row);
        }
        findViewById(R.id.historyAll).setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        int best = new GameScoreStore(this).best();
        if (best > 0) ((TextView) findViewById(R.id.dribbleSubtitle)).setText("Timed, free and star-catching modes · best game " + best);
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
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.launchRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            int pad = (int) (24 * getResources().getDisplayMetrics().density);      // 24 dp in pixels
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad);
            return insets;
        });
        // An Intent is Android's message for "open this screen".
        findViewById(R.id.openShots).setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
        findViewById(R.id.openDribble).setOnClickListener(v -> startActivity(new Intent(this, DribbleActivity.class)));
        findViewById(R.id.historyAll).setOnClickListener(v -> startActivity(new Intent(this, HistoryActivity.class)));
    }
}
