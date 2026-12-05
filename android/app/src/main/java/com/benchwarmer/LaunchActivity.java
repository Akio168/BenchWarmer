package com.benchwarmer;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

/** The start screen: choose the shot tracker or the dribble trainer. Each opens its own full screen; Back returns here. */
public class LaunchActivity extends AppCompatActivity {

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
