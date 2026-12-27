package com.benchwarmer;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.shots.ShotAreas;
import com.benchwarmer.shots.ShotMapStats;
import com.benchwarmer.ui.Appearance;
import com.benchwarmer.ui.AreaBarsView;
import com.benchwarmer.ui.AreaHistoryView;
import com.benchwarmer.ui.HistoryRows;
import com.benchwarmer.ui.ShotMapView;
import com.google.android.material.button.MaterialButtonToggleGroup;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The shot map screen: every make and miss on a half court, for this session or for all of them, with a tap on an area
 * zooming into it and showing how it went session by session.
 *
 * "This session" comes in the Intent (arrays x, y in metres and made); "All time" is read from the history.
 */
public class ShotMapActivity extends AppCompatActivity {

    public static final String EXTRA_XS = "xs", EXTRA_YS = "ys", EXTRA_MADE = "made", EXTRA_COURT = "court",
            EXTRA_CALIBRATED = "calibrated", EXTRA_DEMO = "demo", EXTRA_SHOTS_TOTAL = "shots_total",
            EXTRA_MAKES_TOTAL = "makes_total",      // of all the session's shots, located or not
            EXTRA_STARTED = "started",              // which history record this session is
            EXTRA_TITLE = "title",                  // the session's date
            EXTRA_SIDEWAYS = "sideways";

    private static final int SESSIONS_IN_HISTORY = 8;

    private final List<ShotMapStats.Spot> session = new ArrayList<>();
    private List<SessionRecord> history = new ArrayList<>();        // newest first, only those with shot positions
    private int sessionsEver, makesEver, shotsEver;                 // every session, with shot positions or not
    private CourtModel court;
    private boolean allTime;
    private int filter = ShotMapView.ALL;
    private ShotAreas.Area area;
    private ShotMapView map;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        String uiNight = getIntent().getStringExtra("ui_night");          // screenshots only
        if (uiNight != null) getDelegate().setLocalNightMode("yes".equals(uiNight) ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        super.onCreate(savedInstanceState);
        // Upright like the start screen; sideways only when it is opened from the (sideways) shooting screen.
        if (getIntent().getBooleanExtra(EXTRA_SIDEWAYS, false)) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_shot_map);
        Appearance.matchSystemBars(this);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        read(getIntent());

        map = findViewById(R.id.shotMapView);
        map.setOnArea(tapped -> {
            area = tapped;
            show();
        });
        String asked = getIntent().getStringExtra("ui_area");       // screenshots from adb
        if (asked != null) area = ShotAreas.Area.valueOf(asked);
        // Nothing to draw for this session but something in the history: start on All time.
        allTime = getIntent().hasExtra("ui_all_time") || session.isEmpty() && !history.isEmpty();
        filter = getIntent().getIntExtra("ui_filter", ShotMapView.ALL);
        if (savedInstanceState != null) {                            // the phone was turned: keep what was chosen
            allTime = savedInstanceState.getBoolean("allTime");
            filter = savedInstanceState.getInt("filter");
            String name = savedInstanceState.getString("area");
            area = name == null ? null : ShotAreas.Area.valueOf(name);
        }

        MaterialButtonToggleGroup scope = findViewById(R.id.mapScope), filters = findViewById(R.id.mapFilter);
        scope.check(allTime ? R.id.scopeAll : R.id.scopeSession);
        filters.check(filter == ShotMapView.MAKES ? R.id.filterMakes : filter == ShotMapView.MISSES ? R.id.filterMisses : R.id.filterAll);
        scope.addOnButtonCheckedListener((g, id, on) -> {
            if (!on) return;
            allTime = id == R.id.scopeAll;
            show();
        });
        filters.addOnButtonCheckedListener((g, id, on) -> {
            if (!on) return;
            filter = id == R.id.filterMakes ? ShotMapView.MAKES : id == R.id.filterMisses ? ShotMapView.MISSES : ShotMapView.ALL;
            show();
        });
        findViewById(R.id.mapWhole).setOnClickListener(v -> {
            area = null;
            show();
        });
        findViewById(R.id.mapClose).setOnClickListener(v -> finish());
        show();
    }

    private void read(Intent in) {
        court = new CourtModel(CourtModel.Type.fromName(in.getStringExtra(EXTRA_COURT)));
        if (in.getBooleanExtra(EXTRA_DEMO, false)) {
            addDemoShots(session);
        } else {
            double[] xs = in.getDoubleArrayExtra(EXTRA_XS), ys = in.getDoubleArrayExtra(EXTRA_YS);
            boolean[] made = in.getBooleanArrayExtra(EXTRA_MADE);
            if (xs != null && ys != null && made != null) {
                for (int i = 0; i < xs.length; i++) session.add(new ShotMapStats.Spot(xs[i], ys[i], made[i]));
            }
        }
        for (SessionRecord r : HistoryRows.store(this).list()) {
            sessionsEver++;
            makesEver += r.makes;
            shotsEver += r.attempts;
            if (!r.spots.isEmpty()) history.add(r);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("allTime", allTime);
        out.putInt("filter", filter);
        out.putString("area", area == null ? null : area.name());
    }

    /** Redraws everything from what is chosen. */
    private void show() {
        // the shots on screen, the area of each (on its own court), and their tally
        List<ShotMapStats.Spot> shots = new ArrayList<>();
        List<ShotAreas.Area> areas = new ArrayList<>();
        ShotAreas.Tally tally = new ShotAreas.Tally(), ever = new ShotAreas.Tally();
        for (int i = history.size() - 1; i >= 0; i--) {             // oldest first
            SessionRecord r = history.get(i);
            CourtModel its = new CourtModel(CourtModel.Type.fromName(r.court));
            List<ShotMapStats.Spot> spots = HistoryRows.spots(r);
            ever.add(its, spots);
            if (allTime) add(its, spots, shots, areas, tally);
        }
        if (!allTime) add(court, session, shots, areas, tally);

        int outside = 0;
        for (int i = 0; i < (allTime ? history.size() : 1); i++) {
            CourtModel its = allTime ? new CourtModel(CourtModel.Type.fromName(history.get(i).court)) : court;
            for (ShotMapStats.Spot s : allTime ? HistoryRows.spots(history.get(i)) : session) if (!its.isOnCourt(s.x, s.y)) outside++;
        }

        map.setData(court, shots, areas);
        map.select(area);
        map.setFilter(filter);

        int total = tally.totalShots(), makes = tally.totalMakes();
        Intent in = getIntent();
        int allShots = in.getIntExtra(EXTRA_SHOTS_TOTAL, 0), allMakes = in.getIntExtra(EXTRA_MAKES_TOTAL, -1);
        boolean wholeSession = !allTime && allMakes >= 0 && allShots > 0;
        // The score counts every shot, as the start screen does; the court can only show the ones with a position.
        int m = allTime ? makesEver : wholeSession ? allMakes : makes, n = allTime ? shotsEver : wholeSession ? allShots : total;
        text(R.id.mapScore, m + "/" + n);
        text(R.id.mapPercent, n == 0 ? "" : Math.round(100f * m / n) + "%");
        String title = in.getStringExtra(EXTRA_TITLE);
        text(R.id.mapWhen, allTime ? sessionsEver + (sessionsEver == 1 ? " session" : " sessions") : title == null ? "This session" : title);

        ShotAreas.Area most = tally.mostMisses(), best = tally.best(), busiest = tally.busiest();
        String line;
        if (total == 0) line = "No shot positions here";
        else if (filter == ShotMapView.MISSES && most != null) {
            line = (tally.shots(most) - tally.makes(most)) + " of your " + (total - makes) + " located misses: " + lower(most);
        } else if (best != null) line = "Best area: " + lower(best) + ", " + tally.makes(best) + " of " + tally.shots(best);
        else if (busiest != null && tally.shots(busiest) >= ShotAreas.MIN_FOR_BEST) {
            line = "Most shots: " + lower(busiest) + ", " + tally.makes(busiest) + " of " + tally.shots(busiest);
        } else line = "Too few located shots to compare areas yet";
        text(R.id.mapLine, line);

        String note;
        if (total == 0) {
            note = in.getBooleanExtra(EXTRA_CALIBRATED, false) ? "The court was calibrated, but no shooter was found."
                    : "For a map next time: calibrate the court before you tap Start.";
        } else {
            int of = allTime ? shotsEver : allShots;
            note = of == 0 ? total + " located shots" : total + " of " + of + " shots have a position";
            note += area == null ? ". Tap an area to zoom in; close marks are nudged apart." : ". Tap the court to go back.";
        }
        if (outside > 0) note += " " + outside + (outside == 1 ? " position" : " positions") + " outside the court left out.";
        text(R.id.mapNote, note);

        int made = area == null ? makes : tally.makes(area), of = area == null ? total : tally.shots(area);
        text(R.id.filterAll, "All " + of);
        text(R.id.filterMakes, "Makes " + made);
        text(R.id.filterMisses, "Misses " + (of - made));
        findViewById(R.id.mapWhole).setVisibility(area == null ? View.GONE : View.VISIBLE);
        findViewById(R.id.areaCard).setVisibility(area == null ? View.GONE : View.VISIBLE);
        findViewById(R.id.byArea).setVisibility(area == null && total > 0 ? View.VISIBLE : View.GONE);
        if (area == null) showByArea(tally, ever);
        else showArea(tally, ever);
    }

    private static void add(CourtModel its, List<ShotMapStats.Spot> spots, List<ShotMapStats.Spot> shots,
                            List<ShotAreas.Area> areas, ShotAreas.Tally tally) {
        tally.add(its, spots);
        for (ShotMapStats.Spot s : spots) {
            if (!its.isOnCourt(s.x, s.y)) continue;
            shots.add(s);
            areas.add(ShotAreas.of(its, s.x, s.y));
        }
    }

    private void showByArea(ShotAreas.Tally tally, ShotAreas.Tally ever) {
        boolean misses = filter == ShotMapView.MISSES;
        List<ShotAreas.Area> order = new ArrayList<>();
        for (ShotAreas.Area a : ShotAreas.Area.values()) if (tally.shots(a) > 0) order.add(a);
        // the areas with the most shots (or most misses) first
        Collections.sort(order, (a, b) -> misses ? (tally.shots(b) - tally.makes(b)) - (tally.shots(a) - tally.makes(a))
                : tally.shots(b) - tally.shots(a));
        List<AreaBarsView.Row> rows = new ArrayList<>();
        int allMisses = tally.totalShots() - tally.totalMakes();
        for (ShotAreas.Area a : order) {
            int m = tally.makes(a), n = tally.shots(a);
            if (misses) {
                rows.add(new AreaBarsView.Row(a.label(), (n - m) + " of " + n, allMisses == 0 ? 0 : (n - m) / (float) allMisses, -1, true));
            } else {
                float tick = !allTime && ever.shots(a) >= 3 ? ever.makes(a) / (float) ever.shots(a) : -1;
                String value = m + "/" + n + (n >= 3 ? "  " + Math.round(100f * m / n) + "%" : "");
                rows.add(new AreaBarsView.Row(a.label(), value, n >= 3 ? m / (float) n : 0, tick, false));
            }
        }
        text(R.id.byAreaTitle, misses ? "Where the misses are" : allTime ? "By area" : "By area  (| = your all-time)");
        ((AreaBarsView) findViewById(R.id.areaBars)).setRows(rows);
    }

    private void showArea(ShotAreas.Tally tally, ShotAreas.Tally ever) {
        int m = tally.makes(area), n = tally.shots(area);
        text(R.id.areaName, area.label());
        text(R.id.areaScore, m + "/" + n);
        text(R.id.areaPercent, n >= 3 ? Math.round(100f * m / n) + "%" : "");
        // all time: against everything you shoot; one session: against this area over all sessions
        int rm = allTime ? ever.totalMakes() : ever.makes(area), rn = allTime ? ever.totalShots() : ever.shots(area);
        String against = allTime ? "your average from everywhere" : "your all-time here";
        if (n < 3 || rn < 3) {
            text(R.id.areaCompare, "Too few shots to compare.");
        } else {
            long diff = Math.round(100.0 * m / n - 100.0 * rm / rn);
            text(R.id.areaCompare, diff == 0 ? "Level with " + against
                    : Math.abs(diff) + " points " + (diff > 0 ? "above " : "below ") + against);
        }

        int count = Math.min(SESSIONS_IN_HISTORY, history.size()), current = -1;
        int[] makes = new int[count], shots = new int[count];
        String[] days = new String[count];
        long started = getIntent().getLongExtra(EXTRA_STARTED, history.isEmpty() ? 0 : history.get(0).startedAtMillis);
        for (int i = 0; i < count; i++) {
            SessionRecord r = history.get(count - 1 - i);
            ShotAreas.Tally one = new ShotAreas.Tally();
            one.add(new CourtModel(CourtModel.Type.fromName(r.court)), HistoryRows.spots(r));
            makes[i] = one.makes(area);
            shots[i] = one.shots(area);
            days[i] = new SimpleDateFormat("d", Locale.US).format(new Date(r.startedAtMillis));
            if (r.startedAtMillis == started) current = i;
        }
        ((AreaHistoryView) findViewById(R.id.areaHistory)).setData(makes, shots, days, current);
    }

    private static String lower(ShotAreas.Area a) {
        return a.label().toLowerCase(Locale.US);
    }

    private void text(int id, String s) {
        View v = findViewById(id);
        if (v instanceof Button) ((Button) v).setText(s);
        else ((TextView) v).setText(s);
    }

    /** Made-up shots spread over the court, fixed seed. */
    private static void addDemoShots(List<ShotMapStats.Spot> out) {
        Random r = new Random(7);
        for (int i = 0; i < 46; i++) {
            double angle = Math.toRadians(10 + 160 * r.nextDouble()), far = 1.5 + 6.4 * r.nextDouble();
            out.add(new ShotMapStats.Spot(far * Math.cos(angle), far * Math.sin(angle), r.nextDouble() < 0.5));
        }
    }
}
