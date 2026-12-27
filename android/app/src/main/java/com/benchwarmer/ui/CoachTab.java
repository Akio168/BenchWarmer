package com.benchwarmer.ui;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.benchwarmer.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;
import java.io.InputStream;

/**
 * The Coach tab before the coach exists: an EXAMPLE card with LeBron James and what his free throws measure next to the usual
 * NBA range. Nothing here is about the player yet, and the screen says so.
 *
 * Ranges: {@code ml/configs/form_reference.json} (58 shooters, 5th to 95th percentile). His values: the middle of his 3 free
 * throws in the same data (Free Throw Open Data by lblommesteyn, CC BY 4.0).
 */
public final class CoachTab {

    private CoachTab() { }

    public static void bind(Activity screen) {
        bar(screen, R.id.barKnee, R.id.barKneeValue, "43°", 10, 95, 28.5f, 73.1f, 42.6f);
        bar(screen, R.id.barElbow, R.id.barElbowValue, "148°", 100, 180, 122.7f, 165.5f, 148.5f);
        bar(screen, R.id.barRelease, R.id.barReleaseValue, "0.94 × torso", 0.5f, 1.2f, 0.69f, 1.00f, 0.94f);
        bar(screen, R.id.barLean, R.id.barLeanValue, "-7°", -18, 12, -11.4f, 5.4f, -7.1f);

        ImageView photo = screen.findViewById(R.id.coachPhoto);
        try (InputStream in = screen.getAssets().open("coach/lebron.jpg")) {       // not in the repository: may be absent
            Bitmap picture = BitmapFactory.decodeStream(in);
            photo.setImageBitmap(picture);
        } catch (IOException e) {
            photo.setVisibility(View.GONE);
        }

        screen.findViewById(R.id.filmButton).setOnClickListener(v -> new MaterialAlertDialogBuilder(screen)
                .setTitle("Film your free throws")
                .setMessage("1. Phone upright, side-on, on your shooting-arm side.\n\n2. 3 to 4 metres away.\n\n"
                        + "3. Your whole body in the picture, with room above your head.\n\n4. Shoot 10 to 15 free throws.\n\n"
                        + "Use the phone's camera app. The coach cannot analyse the video yet.")
                .setPositiveButton("Got it", null)
                .show());
    }

    private static void bar(Activity screen, int barId, int textId, String shown, float min, float max, float low, float high, float value) {
        ((RangeBarView) screen.findViewById(barId)).set(min, max, low, high, value);
        ((TextView) screen.findViewById(textId)).setText(shown);
    }
}
