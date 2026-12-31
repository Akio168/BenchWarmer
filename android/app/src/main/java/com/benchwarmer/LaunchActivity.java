package com.benchwarmer;

import com.benchwarmer.ui.Appearance;
import android.app.Activity;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.Context;
import android.view.Window;
import android.os.Build;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.os.Bundle;
import android.transition.TransitionManager;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewParent;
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
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.data.HomeStats;
import com.benchwarmer.data.PlayerProfile;
import com.benchwarmer.data.PlayerStore;
import com.benchwarmer.data.WeeklyGoal;
import com.benchwarmer.data.GameScoreStore;
import com.benchwarmer.shots.ContestRound;
import com.benchwarmer.ui.ContestBoardView;
import com.benchwarmer.ui.GuidePhotoView;
import com.benchwarmer.ui.CoachTab;
import com.benchwarmer.ui.DribbleTab;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.benchwarmer.ui.JerseyView;
import com.benchwarmer.ui.LoadingView;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.benchwarmer.data.SessionRecord;
import com.benchwarmer.data.ShotClips;
import com.benchwarmer.data.sync.SupabaseConfig;
import com.benchwarmer.data.sync.SyncManager;
import com.benchwarmer.shots.CameraPosition;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.ui.HistoryRows;
import com.benchwarmer.ui.RingView;
import com.benchwarmer.ui.ShotMapView;
import com.benchwarmer.ui.ThemeSwitch;
import com.benchwarmer.ui.TrendView;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The start screen, in four tabs: Home (player, weekly goals, totals, trend), Shoot (free shooting or the 3-point contest, with
 * the sessions), Dribble and Coach. The camera screens open full screen from here and Back returns to the same tab.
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
    private static final String PREFS = "benchwarmer";                  // shared with the camera screens
    private static final String PREF_LAST = "last_activity";            // "free", "contest" or "dribble"
    private static final String STATE_TAB = "tab";
    private static final int[] TAB_IDS = {R.id.tab_home, R.id.tab_shoot, R.id.tab_dribble, R.id.tab_coach};
    private static final int[] PAGE_IDS = {R.id.tabHome, R.id.tabShoot, R.id.tabDribble, R.id.tabCoach};
    private static final int[] SCROLL_IDS = {R.id.homeScroll, R.id.shootScroll, R.id.dribbleScroll, R.id.coachScroll};

    private SharedPreferences prefs;
    private BottomNavigationView tabs;
    private DribbleTab dribbleTab;
    private OnBackPressedCallback backToHome;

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
        showEverything();
        if (getIntent().hasExtra("ui_demo_history") || getIntent().hasExtra("ui_empty")) return;
        // Fetch what another phone added and send what is new here; redraw only if something arrived.
        SyncManager.run(this, (error, changed) -> {
            if (shownDataVersion != SyncManager.dataVersion() && !isDestroyed()) showEverything();
        });
    }

    private int shownDataVersion;      // SyncManager.dataVersion() the screen was last filled with

    /** Fills every tab from what is saved on the phone. */
    private void showEverything() {
        shownDataVersion = SyncManager.dataVersion();
        boolean demo = getIntent().hasExtra("ui_demo_history");          // made-up sessions, for looking at the design
        sessions = demo ? demoSessions() : HistoryRows.store(this).list();          // newest first
        if (getIntent().hasExtra("ui_empty")) sessions = new ArrayList<>();   // screenshots: the page before the first session
        stats = new HomeStats(sessions, SESSIONS_IN_CHART);
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        ((TextView) findViewById(R.id.greeting)).setText((hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening"));

        showPlayer();
        dribbleTab.refresh();
        showShootChoices();
        showContinue();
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
            ((TextView) findViewById(R.id.featuredHint)).setText("No sessions yet. Tap Start free shooting: your shots land here.");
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

    /** One row per goal of the player's position. */
    private void showGoals(PlayerProfile p) {
        ViewGroup list = findViewById(R.id.goalList);
        list.removeAllViews();
        List<WeeklyGoal> goals = WeeklyGoal.forPosition(p.position, sessions, System.currentTimeMillis());
        int reached = 0;
        for (WeeklyGoal g : goals) {
            if (g.reached()) reached++;
            View row = getLayoutInflater().inflate(R.layout.row_goal, list, false);
            ((TextView) row.findViewById(R.id.goalName)).setText(g.label);
            ((TextView) row.findViewById(R.id.goalCount)).setText(g.needsMap ? "needs court setup"
                    : quiet(g.done + " / " + g.target + (g.reached() ? "  \u2713" : ""), " / " + g.target, 1f));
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
        ((TextView) findViewById(R.id.goalText)).setText(reached + " of " + goals.size() + (goals.size() == 1 ? " goal" : " goals"));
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
        darkNavigationBar(sheet);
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

    /** The session picked in the chart on Home, shown right above the bars. */
    private void showPick(SessionRecord r) {
        ((TextView) findViewById(R.id.trendScore)).setText(r.makes + "/" + r.attempts
                + (r.attempts > 0 ? "  \u00B7  " + Math.round(100f * r.makes / r.attempts) + "%" : ""));
        ((TextView) findViewById(R.id.trendCaption)).setText(HistoryRows.date(r) + "  \u00B7  "
                + CameraPosition.fromTag(r.camera).label() + "  \u00B7  " + HistoryRows.length(r));
        ((ShotMapView) findViewById(R.id.trendMap)).setData(new CourtModel(CourtModel.Type.fromName(r.court)), HistoryRows.spots(r));
        findViewById(R.id.trendPick).setOnClickListener(v -> HistoryActivity.openMap(this, r));
    }

    /** Puts the newest session in the big card on the Shoot tab. */
    private void show(SessionRecord r) {
        showPhoto(r);
        featured = r;
        showPick(r);
        showRecent();
        ((TextView) findViewById(R.id.featuredDate)).setText(HistoryRows.date(r));
        ((TextView) findViewById(R.id.featuredScore)).setText(quiet(r.makes + "/" + r.attempts, "/" + r.attempts, 0.65f));
        ((TextView) findViewById(R.id.featuredDetail)).setText(CameraPosition.fromTag(r.camera).label() + " · "
                + HistoryRows.length(r) + change(r));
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

    private void setUpTabs(Bundle savedInstanceState) {
        tabs = findViewById(R.id.tabs);
        backToHome = new OnBackPressedCallback(false) {               // Back from another tab goes to Home, not out of the app
            @Override
            public void handleOnBackPressed() {
                tabs.setSelectedItemId(R.id.tab_home);
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backToHome);
        tabs.setOnItemSelectedListener(item -> {
            showTab(item.getItemId());
            return true;
        });
        MaterialButtonToggleGroup shootMode = findViewById(R.id.shootMode);
        shootMode.check("contest".equals(prefs.getString(PREF_LAST, "free")) ? R.id.modeShootContest : R.id.modeShootFree);
        shootMode.addOnButtonCheckedListener((g, id, on) -> {
            if (on) showShootChoices();
        });
        findViewById(R.id.startShoot).setOnClickListener(v -> startShooting(shootingContest()));
        findViewById(R.id.cameraRow).setOnClickListener(v -> chooseCamera());
        View guide = findViewById(R.id.howToSetUp);
        guide.setVisibility(GuidePhotoView.available(this) ? View.VISIBLE : View.GONE);
        guide.setOnClickListener(v -> startActivity(new Intent(this, GuideActivity.class)));
        // Screenshots from adb: --ez ui_guide true, with --ei ui_step 0..3 and --ef ui_t seconds.
        if (getIntent().hasExtra("ui_guide") && savedInstanceState == null) {
            startActivity(new Intent(this, GuideActivity.class).putExtras(getIntent().getExtras()));
        }
        dribbleTab = new DribbleTab(this, () -> prefs.edit().putString(PREF_LAST, "dribble").apply());
        CoachTab.bind(this);
        for (int id : new int[]{R.id.settingsHome, R.id.settingsShoot, R.id.settingsDribble, R.id.settingsCoach}) {
            findViewById(id).setOnClickListener(v -> showSettings());
        }
        findViewById(R.id.continueButton).setOnClickListener(v -> {
            String last = prefs.getString(PREF_LAST, "free");
            if ("dribble".equals(last)) tabs.setSelectedItemId(R.id.tab_dribble);
            else startShooting("contest".equals(last));
        });
        String asked = getIntent().getStringExtra("ui_tab");             // screenshots: shoot, dribble or coach
        int first = savedInstanceState != null ? savedInstanceState.getInt(STATE_TAB, R.id.tab_home)
                : "shoot".equals(asked) ? R.id.tab_shoot : "dribble".equals(asked) ? R.id.tab_dribble
                : "coach".equals(asked) ? R.id.tab_coach : R.id.tab_home;
        tabs.setSelectedItemId(first);
        showTab(first);
        if (getIntent().hasExtra("ui_contest_tab")) shootMode.check(R.id.modeShootContest);     // screenshots
        if (getIntent().hasExtra("ui_hub_settings")) tabs.post(this::showSettings);
    }

    private static int tabIndex(int tabId) {
        for (int i = 0; i < TAB_IDS.length; i++) if (TAB_IDS[i] == tabId) return i;
        return 0;
    }

    private void showTab(int tabId) {
        int shown = tabIndex(tabId);
        for (int i = 0; i < PAGE_IDS.length; i++) findViewById(PAGE_IDS[i]).setVisibility(i == shown ? View.VISIBLE : View.GONE);
        backToHome.setEnabled(shown != 0);
    }

    /** A theme change rebuilds the screen: keep the tab. */
    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(STATE_TAB, tabs.getSelectedItemId());
    }

    private boolean shootingContest() {
        return ((MaterialButtonToggleGroup) findViewById(R.id.shootMode)).getCheckedButtonId() == R.id.modeShootContest;
    }

    private void startShooting(boolean contest) {
        prefs.edit().putString(PREF_LAST, contest ? "contest" : "free").apply();
        Intent i = new Intent(this, MainActivity.class);
        if (contest) i.putExtra(MainActivity.EXTRA_CONTEST, true);
        if (GuideActivity.shouldShow(this)) i = new Intent(this, GuideActivity.class).putExtra(GuideActivity.EXTRA_THEN, i);
        startActivity(i);
    }

    /** Free shooting shows your sessions; the contest shows its best score and rules. */
    private void showShootChoices() {
        boolean contest = shootingContest();
        findViewById(R.id.contestCard).setVisibility(contest ? View.VISIBLE : View.GONE);
        findViewById(R.id.shootHistory).setVisibility(contest ? View.GONE : View.VISIBLE);
        GameScoreStore scores = new GameScoreStore(this);
        int best = scores.bestContest();
        ContestRound last = ContestRound.fromCode(scores.lastContest());
        ((ContestBoardView) findViewById(R.id.contestBoard)).setRound(last);
        TextView contestBig = findViewById(R.id.contestCardBig);
        contestBig.setText(best == 0 ? "No score yet" : best + " / 34");
        contestBig.setTextSize(best == 0 ? 30 : 48);
        ((TextView) findViewById(R.id.contestCardSmall)).setText(best == 0 ? "Play all 25 balls to set one. Amber rings are worth 2."
                : "Your best. Below: your last round, " + last.points() + " points. Amber rings are worth 2.");
        ((Button) findViewById(R.id.startShoot)).setText(contest ? "Start 3-point contest" : "Start free shooting");
        ((TextView) findViewById(R.id.shootCamera))
                .setText(CameraPosition.fromTag(prefs.getString("camera_position", null)).label());
    }

    private void chooseCamera() {
        CameraPosition[] all = CameraPosition.values();
        String[] names = new String[all.length];
        for (int i = 0; i < all.length; i++) names[i] = all[i].label();
        int now = CameraPosition.fromTag(prefs.getString("camera_position", null)).ordinal();
        new MaterialAlertDialogBuilder(this)
                .setTitle("Where will the phone stand?")
                .setSingleChoiceItems(names, now, (d, which) -> {
                    if (which != now) {                                  // a court calibration only fits the place it was made in
                        prefs.edit().putString("camera_position", all[which].tag()).remove("court_calibration").apply();
                    }
                    d.dismiss();
                    showShootChoices();
                })
                .show();
    }

    private void showContinue() {
        String last = prefs.getString(PREF_LAST, "free");
        ((Button) findViewById(R.id.continueButton)).setText("dribble".equals(last) ? "Continue dribbling"
                : "contest".equals(last) ? "Continue 3-point contest" : "Continue free shooting");
    }

    /** A new line saying how the percentage moved since the session before, or nothing for the first session. */
    private String change(SessionRecord r) {
        int i = sessions.indexOf(r);                                     // newest first: the one before is the next in the list
        if (i < 0 || i + 1 >= sessions.size() || r.attempts == 0 || sessions.get(i + 1).attempts == 0) return "";
        long diff = Math.round(r.percent() - sessions.get(i + 1).percent());
        if (diff == 0) return "\nLevel with the one before";
        return "\n" + (diff > 0 ? "Up " : "Down ") + Math.abs(diff) + (Math.abs(diff) == 1 ? " point" : " points") + " on the one before";
    }

    /** The text with its {@code tail} part greyed out and drawn at {@code size} times the normal size. */
    private CharSequence quiet(String text, String tail, float size) {
        SpannableString out = new SpannableString(text);             // a string that can carry styling for parts of it
        int from = text.indexOf(tail), to = from + tail.length();
        out.setSpan(new ForegroundColorSpan(getColor(R.color.text_muted)), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new RelativeSizeSpan(size), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return out;
    }

    /**
     * The photo behind each tab's title, from assets/photos (not in git). Without the files the header stays plain dark.
     * The files are small (about 30 KB), so they are read right here.
     */
    private void showHeaderPhotos() {
        int[] views = {R.id.photoHome, R.id.photoShoot, R.id.photoDribble, R.id.photoCoach};
        String[] names = {"home", "shoot", "dribble", "coach"};
        for (int i = 0; i < views.length; i++) {
            try (InputStream in = getAssets().open("photos/" + names[i] + ".webp")) {
                ((ImageView) findViewById(views[i])).setImageBitmap(BitmapFactory.decodeStream(in));
            } catch (IOException e) {
                // no photo: the plain dark header is fine
            }
        }
    }

    /**
     * The page draws behind the status and navigation bars and keeps clear of them itself. After a light/dark switch Android
     * reuses the old window, and the containers it builds around our layout then pad it below the status bar as well, so the
     * insets never reach us. This switches that padding off on each of them.
     */
    private void keepPageBehindSystemBars() {
        View root = findViewById(R.id.launchRoot);
        for (ViewParent p = root.getParent(); p instanceof View && p != getWindow().getDecorView(); p = p.getParent()) {
            View outer = (View) p;
            outer.setFitsSystemWindows(false);
            outer.setPadding(0, 0, 0, 0);
        }
        ViewCompat.requestApplyInsets(root);
    }

    /** Light mode: the photo stops just under the title, where the cream page starts (its foreground draws that edge). */
    private void sizeHeaderPhotos(int statusBar) {
        float dp = getResources().getDisplayMetrics().density;
        int[] photos = {R.id.photoHome, R.id.photoShoot, R.id.photoDribble, R.id.photoCoach};
        for (int id : photos) {
            View photo = findViewById(id);
            int hero = id == R.id.photoHome ? 140 : 156;                 // the header heights in the layout
            photo.getLayoutParams().height = statusBar + Math.round((hero + 18) * dp);
            photo.requestLayout();
        }
    }

    /**
     * Light mode: white clock and battery while the photo is behind them; once the page has scrolled past it, dark ones
     * on a cream strip. Checked before every frame is drawn, which also covers switching tabs.
     */
    private void followPhotoWithStatusBar() {
        View scrim = findViewById(R.id.statusScrim);
        scrim.setBackgroundColor(ContextCompat.getColor(this, R.color.bg));
        int[] contents = {R.id.homeContent, R.id.shootContent, R.id.dribbleContent, R.id.coachContent};
        int[] photos = {R.id.photoHome, R.id.photoShoot, R.id.photoDribble, R.id.photoCoach};
        scrim.getViewTreeObserver().addOnPreDrawListener(() -> {
            boolean past = false;
            for (int i = 0; i < contents.length; i++) {
                View page = (View) findViewById(contents[i]).getParent().getParent();          // the tab's ScrollView
                if (page.isShown()) past = page.getScrollY() > findViewById(photos[i]).getHeight() - 2 * scrim.getHeight();
            }
            float alpha = past ? 1f : 0f;
            if (scrim.getAlpha() != alpha) {
                scrim.setAlpha(alpha);
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightStatusBars(past);
            }
            return true;
        });
    }

    /** A sheet has its own window: without this some phones draw a pale strip behind the gesture bar in the dark theme. */
    private void darkNavigationBar(BottomSheetDialog sheet) {
        Window window = sheet.getWindow();
        if (window == null) return;
        if (Build.VERSION.SDK_INT >= 29) window.setNavigationBarContrastEnforced(false);
        WindowCompat.getInsetsController(window, window.getDecorView())
                .setAppearanceLightNavigationBars(getResources().getBoolean(R.bool.light_bars));
    }

    private void showSettings() {
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        sheet.setContentView(R.layout.dialog_hub_settings);
        MaterialSwitch speech = sheet.findViewById(R.id.hubSpeech);
        speech.setChecked(prefs.getBoolean("spoken_results", true));
        speech.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean("spoken_results", on).apply());
        MaterialButtonToggleGroup countdown = sheet.findViewById(R.id.hubCountdown);
        int[] ids = {R.id.hub10, R.id.hub5, R.id.hub0}, seconds = {10, 5, 0};
        for (int i = 0; i < ids.length; i++) if (prefs.getInt("start_countdown_s", 10) == seconds[i]) countdown.check(ids[i]);
        countdown.addOnButtonCheckedListener((g, id, on) -> {
            for (int i = 0; on && i < ids.length; i++) if (ids[i] == id) prefs.edit().putInt("start_countdown_s", seconds[i]).apply();
        });
        sheet.findViewById(R.id.hubPlayer).setOnClickListener(v -> {
            sheet.dismiss();
            editPlayer();
        });
        sheet.findViewById(R.id.hubHistory).setOnClickListener(v -> {
            sheet.dismiss();
            startActivity(new Intent(this, HistoryActivity.class));
        });
        View backup = sheet.findViewById(R.id.hubBackup);
        backup.setVisibility(SupabaseConfig.available() ? View.VISIBLE : View.GONE);
        backup.setOnClickListener(v -> {
            sheet.dismiss();
            startActivity(new Intent(this, AccountActivity.class));
        });
        sheet.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        sheet.getBehavior().setSkipCollapsed(true);
        sheet.show();
        darkNavigationBar(sheet);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        String uiNight = getIntent().getStringExtra("ui_night");          // screenshots only; the saved choice is not touched
        if (uiNight != null) getDelegate().setLocalNightMode("yes".equals(uiNight) ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_launch);
        keepPageBehindSystemBars();
        Appearance.matchSystemBars(this);
        // The top of every tab is a dark photo, so the clock and battery icons start out white in both themes.
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightStatusBars(false);
        showHeaderPhotos();
        if (getResources().getBoolean(R.bool.light_bars)) followPhotoWithStatusBar();
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.launchRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, 0);               // the photo runs up under the status bar ...
            for (int id : new int[]{R.id.homeContent, R.id.shootContent, R.id.dribbleContent, R.id.coachContent}) {
                View content = findViewById(id);                     // ... and only the content keeps clear of it
                content.setPadding(content.getPaddingLeft(), bars.top, content.getPaddingRight(), content.getPaddingBottom());
            }
            View scrim = findViewById(R.id.statusScrim);
            scrim.getLayoutParams().height = bars.top;
            scrim.requestLayout();
            if (getResources().getBoolean(R.bool.light_bars)) sizeHeaderPhotos(bars.top);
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
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        setUpTabs(savedInstanceState);
        // Screenshots from adb: --ez ui_map true opens the newest session's shot map (with any ui_area, ui_all_time, ui_filter).
        if (getIntent().hasExtra("ui_map") && savedInstanceState == null) {
            List<SessionRecord> all = HistoryRows.store(this).list();
            if (!all.isEmpty()) startActivity(HistoryActivity.mapIntent(this, all.get(0)).putExtras(getIntent().getExtras()));
        }
        findViewById(R.id.historyAll).setOnClickListener(v -> startActivity(new Intent(this, HistoryActivity.class)));
        findViewById(R.id.featuredCard).setOnClickListener(v -> {
            if (featured != null) HistoryActivity.openMap(this, featured);
        });
        ((TrendView) findViewById(R.id.trend)).setOnPick(i -> showPick(stats.trend.get(i)));    // shown on Home itself; the Shoot tab keeps the newest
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
            ScrollView scroll = findViewById(SCROLL_IDS[tabIndex(tabs.getSelectedItemId())]);
            scroll.postDelayed(() -> scroll.fullScroll(View.FOCUS_DOWN), 1500);
        }
    }
}
