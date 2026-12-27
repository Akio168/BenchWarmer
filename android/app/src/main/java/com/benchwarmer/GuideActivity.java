package com.benchwarmer;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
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

import com.benchwarmer.ui.Appearance;
import com.benchwarmer.ui.GuideCardView;
import com.benchwarmer.ui.GuidePhotoView;

/**
 * How to set the phone up for shooting, in four steps. Shown the first time shooting is started, and again from
 * "How to set up" on the Shoot tab.
 */
public class GuideActivity extends AppCompatActivity {

    /** Where to go when the guide is finished or skipped; absent when it was only opened to read it. */
    public static final String EXTRA_THEN = "then";

    private static final String PREFS = "guide", KEY_SEEN = "shooting_seen", STATE_STEP = "step";

    private static final String[][] STEPS = {
            {"Stand the phone to the side", "Off the court, 7 to 8 m from the hoop, about 1.7 m high."},
            {"Fit yourself and the hoop", "Leave room above the rim. Keep the phone still once it locks on."},
            {"Mark the painted area", "Menu, then Calibrate court: four taps. Do it again if the phone moves. This puts your shots on the map."},
            {"Press Start and shoot", "Walk to your spot during the countdown. The score is read out to you."}};

    private int step;
    private OnBackPressedCallback stepBack;

    /** True until the guide has been finished once (and only in a build that has its pictures). */
    public static boolean shouldShow(Context context) {
        return !context.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_SEEN, false) && GuidePhotoView.available(context);
    }

    /** Made for dark, like the camera screens. It has to be chosen this early, or menus and buttons stay light. */
    @Override
    protected void attachBaseContext(Context base) {
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        super.attachBaseContext(base);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_guide);
        Appearance.matchSystemBars(this);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.guideRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        ((GuideCardView) findViewById(R.id.guideCard)).follow(findViewById(R.id.guidePhoto));
        step = savedInstanceState != null ? savedInstanceState.getInt(STATE_STEP) : getIntent().getIntExtra("ui_step", 0);

        stepBack = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                show(step - 1);
            }
        };
        getOnBackPressedDispatcher().addCallback(this, stepBack);
        findViewById(R.id.guideSkip).setOnClickListener(v -> finishGuide());
        findViewById(R.id.guideNext).setOnClickListener(v -> {
            if (step < STEPS.length - 1) show(step + 1);
            else finishGuide();
        });
        show(step);
    }

    private void show(int which) {
        step = Math.max(0, Math.min(STEPS.length - 1, which));
        float fixed = getIntent().getFloatExtra("ui_t", -1);                     // screenshots from adb
        ((GuidePhotoView) findViewById(R.id.guidePhoto)).show(step, fixed);
        ((GuideCardView) findViewById(R.id.guideCard)).show(step, fixed);
        ((TextView) findViewById(R.id.guideTitle)).setText(STEPS[step][0]);
        ((TextView) findViewById(R.id.guideBody)).setText(STEPS[step][1]);
        ((Button) findViewById(R.id.guideNext)).setText(step == STEPS.length - 1 ? "Got it" : "Next");
        ViewGroup dashes = findViewById(R.id.guideProgress);
        for (int i = 0; i < dashes.getChildCount(); i++) {
            dashes.getChildAt(i).setBackgroundTintList(ColorStateList.valueOf(getColor(i <= step ? R.color.action : R.color.surface_high)));
        }
        stepBack.setEnabled(step > 0);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt(STATE_STEP, step);
    }

    private void finishGuide() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_SEEN, true).apply();
        Intent then = getIntent().getParcelableExtra(EXTRA_THEN);
        if (then != null) startActivity(then);
        finish();
    }
}
