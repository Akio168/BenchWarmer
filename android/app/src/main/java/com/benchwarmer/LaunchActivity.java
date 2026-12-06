package com.benchwarmer;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

/** The start screen: choose the shot tracker or the dribble trainer. Each opens its own full screen; Back returns here. */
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
    }
}
