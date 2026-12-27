package com.benchwarmer;

import com.benchwarmer.ui.Appearance;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.data.HistoryStore;
import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.ui.HistoryRows;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;

/** Every past shooting session, newest first. Tap a row for its shot map, hold it to delete it. */
public class HistoryActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_history);
        Appearance.matchSystemBars(this);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.historyRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            int pad = (int) (16 * getResources().getDisplayMetrics().density);
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad);
            return insets;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        show();
    }

    private void show() {
        HistoryStore store = HistoryRows.store(this);
        List<SessionRecord> all = store.list();           // a few small files: quick enough to read here
        ViewGroup list = findViewById(R.id.historyList);
        list.removeAllViews();
        ((TextView) findViewById(R.id.historyInfo)).setText(all.isEmpty()
                ? "No sessions yet. Open the Shot tracker and tap Start."
                : "Tap a session for its shot map, hold it to delete it.");
        for (SessionRecord r : all) {
            View row = HistoryRows.row(getLayoutInflater(), list, r);
            row.setOnClickListener(v -> openMap(this, r));
            row.setOnLongClickListener(v -> {
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Delete this session?")
                        .setMessage(HistoryRows.date(r) + "\nThis cannot be undone.")
                        .setPositiveButton("Delete", (d, w) -> {
                            store.delete(r.startedAtMillis);
                            show();
                        })
                        .setNegativeButton("Keep", null)
                        .show();
                return true;
            });
            list.addView(row);
        }
    }

    /** The shot map of a saved session. */
    static void openMap(Activity from, SessionRecord r) {
        from.startActivity(mapIntent(from, r));
    }

    static Intent mapIntent(Activity from, SessionRecord r) {
        int n = r.spots.size();
        double[] xs = new double[n], ys = new double[n];
        boolean[] made = new boolean[n];
        for (int i = 0; i < n; i++) {
            xs[i] = r.spots.get(i).x;
            ys[i] = r.spots.get(i).y;
            made[i] = r.spots.get(i).made;
        }
        return new Intent(from, ShotMapActivity.class)
                .putExtra(ShotMapActivity.EXTRA_TITLE, HistoryRows.date(r))
                .putExtra(ShotMapActivity.EXTRA_SIDEWAYS, from instanceof MainActivity)
                .putExtra(ShotMapActivity.EXTRA_STARTED, r.startedAtMillis).putExtra(ShotMapActivity.EXTRA_MAKES_TOTAL, r.makes)
                .putExtra(ShotMapActivity.EXTRA_COURT, r.court)
                .putExtra(ShotMapActivity.EXTRA_CALIBRATED, n > 0)
                .putExtra(ShotMapActivity.EXTRA_XS, xs).putExtra(ShotMapActivity.EXTRA_YS, ys)
                .putExtra(ShotMapActivity.EXTRA_MADE, made).putExtra(ShotMapActivity.EXTRA_SHOTS_TOTAL, r.attempts);
    }
}
