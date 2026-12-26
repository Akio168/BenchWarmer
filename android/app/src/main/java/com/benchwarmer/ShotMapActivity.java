package com.benchwarmer;

import com.benchwarmer.ui.Appearance;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.shots.ShotMapStats;
import com.benchwarmer.ui.ShotMapView;

import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * The shot map screen: a half court with a mark for every located shot, and the totals per zone.
 *
 * It is started with the shots in the Intent (arrays x, y in metres and made), so it needs no database:
 *   "xs", "ys" (double[]), "made" (boolean[]), "court" (CourtModel.Type name), "calibrated" (boolean),
 *   "demo" (boolean: show made-up shots, for looking at the design).
 */
public class ShotMapActivity extends AppCompatActivity {

    public static final String EXTRA_XS = "xs", EXTRA_YS = "ys", EXTRA_MADE = "made", EXTRA_COURT = "court",
            EXTRA_CALIBRATED = "calibrated", EXTRA_DEMO = "demo", EXTRA_SHOTS_TOTAL = "shots_total",
            EXTRA_TITLE = "title";      // opened from the history: the session's date and score

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        String uiNight = getIntent().getStringExtra("ui_night");          // screenshots only; the saved choice is not touched
        if (uiNight != null) getDelegate().setLocalNightMode("yes".equals(uiNight) ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_shot_map);
        Appearance.matchSystemBars(this);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        Intent in = getIntent();
        CourtModel court = new CourtModel(CourtModel.Type.fromName(in.getStringExtra(EXTRA_COURT)));
        ShotMapStats stats = new ShotMapStats(court);
        boolean demo = in.getBooleanExtra(EXTRA_DEMO, false);
        if (demo) {
            addDemoShots(stats, court);
        } else {
            double[] xs = in.getDoubleArrayExtra(EXTRA_XS), ys = in.getDoubleArrayExtra(EXTRA_YS);
            boolean[] made = in.getBooleanArrayExtra(EXTRA_MADE);
            if (xs != null && ys != null && made != null) {
                for (int i = 0; i < xs.length; i++) stats.add(new ShotMapStats.Spot(xs[i], ys[i], made[i]));
            }
        }

        ((ShotMapView) findViewById(R.id.shotMapView)).setData(court, stats.spots());
        String title = in.getStringExtra(EXTRA_TITLE);
        if (title != null) ((TextView) findViewById(R.id.mapTitle)).setText(title);
        ((TextView) findViewById(R.id.mapStats)).setText(title != null && stats.spots().isEmpty()
                ? "No shot positions were recorded in this session.\n\nFor a map next time: calibrate the court before you tap Start."
                : describe(stats, in.getBooleanExtra(EXTRA_CALIBRATED, false), in.getIntExtra(EXTRA_SHOTS_TOTAL, 0), demo));
        findViewById(R.id.mapClose).setOnClickListener(v -> finish());
    }

    private static String describe(ShotMapStats stats, boolean calibrated, int shotsTotal, boolean demo) {
        StringBuilder sb = new StringBuilder();
        if (demo) sb.append("(made-up shots, for the design)\n\n");
        if (stats.spots().isEmpty()) {
            sb.append("No shot positions yet.\n\n");
            sb.append(calibrated ? "The court is calibrated.\n" : "1. Calibrate the court:\n   Settings > Calibrate court.\n");
            sb.append("2. A person detector must see\n   the shooter. The current model\n   only finds ball and rim; the v2\n   model also finds people.\n");
            if (shotsTotal > 0) sb.append("\n").append(shotsTotal).append(" shots counted without a position.");
            return sb.toString();
        }
        Map<CourtModel.Zone, ShotMapStats.ZoneCount> z = stats.byZone();
        for (CourtModel.Zone zone : CourtModel.Zone.values()) {
            if (zone == CourtModel.Zone.OUTSIDE && z.get(zone).attempts == 0) continue;
            sb.append(String.format(Locale.US, "%-11s %s%n", zone.label(), z.get(zone).text()));
        }
        sb.append("\n").append(stats.twoThreeText());
        int missing = shotsTotal - stats.spots().size();
        if (missing > 0) sb.append("\n\n").append(missing).append(" shots had no position.");
        return sb.toString();
    }

    /** Made-up shots spread over the court, fixed seed. */
    private static void addDemoShots(ShotMapStats stats, CourtModel court) {
        Random r = new Random(7);
        for (int i = 0; i < 46; i++) {
            double u = r.nextDouble();
            double x, y;
            if (u < 0.28) {                                         // paint
                x = -2.2 + 4.4 * r.nextDouble();
                y = -1.0 + 4.5 * r.nextDouble();
            } else if (u < 0.62) {                                  // mid-range
                double a = Math.toRadians(-70 + 140 * r.nextDouble()), d = 3.6 + 2.6 * r.nextDouble();
                x = d * Math.sin(a);
                y = d * Math.cos(a);
            } else if (u < 0.88) {                                  // three
                double a = Math.toRadians(-80 + 160 * r.nextDouble()), d = 6.9 + 1.2 * r.nextDouble();
                x = d * Math.sin(a);
                y = d * Math.cos(a);
            } else {                                                // corner three
                x = (r.nextBoolean() ? 1 : -1) * (6.8 + 0.3 * r.nextDouble());
                y = -1.2 + 2.0 * r.nextDouble();
            }
            CourtModel.Zone z = court.zone(x, y);
            double p = z == CourtModel.Zone.PAINT ? 0.62 : z == CourtModel.Zone.MID_RANGE ? 0.42 : 0.33;
            stats.add(new ShotMapStats.Spot(x, y, r.nextDouble() < p));
        }
    }
}
