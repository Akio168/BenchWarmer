package com.benchwarmer;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.shots.CourtCalibration;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.shots.Homography;
import com.benchwarmer.ui.CalibrationView;

import java.util.ArrayList;
import java.util.List;

/**
 * Court calibration: the user taps the four corners of the key on a FROZEN picture (so a shaky hand can't move the
 * picture) and sees the court's lines drawn from the result, to check them against the real lines before saving.
 *
 * In:  "image" (path of the saved picture) or "demo" (a made-up court picture), "court" (CourtModel.Type name),
 *      "offsetX"/"offsetY" (camera shake offset of that picture, passed back unchanged).
 * Out: RESULT_OK with "taps" (double[8], picture pixels), "frameW", "frameH", "court", "offsetX", "offsetY".
 */
public class CalibrationActivity extends AppCompatActivity {

    public static final String EXTRA_IMAGE = "image", EXTRA_DEMO = "demo", EXTRA_COURT = "court",
            EXTRA_OFFSET_X = "offsetX", EXTRA_OFFSET_Y = "offsetY", EXTRA_FRAME_W = "frameW", EXTRA_FRAME_H = "frameH",
            RESULT_TAPS = "taps", RESULT_LANDMARKS = "landmarks";

    private static final String[] STEPS = {
            "1/4  Tap a corner of the KEY (the painted box under the basket) where it meets the BASELINE, the line under the basket.",
            "2/4  Tap the OTHER corner of the key on the baseline.",
            "3/4  Tap the free-throw-line corner of the key on the same side as tap 2.",
            "4/4  Tap the free-throw-line corner of the key on the same side as tap 1."};

    /**
     * Landmark mode: the order in which landmarks are asked for (indexes into CourtModel.landmarks()): the ones a camera
     * standing on the court usually sees first (far end of the court), the near ones last. Any can be skipped.
     */
    private static final int[] LANDMARK_ORDER = {0, 1, 5, 6, 7, 8, 9, 4, 2, 3};

    private boolean landmarkMode;
    private final List<Integer> ids = new ArrayList<>();             // landmark of each placed marker (landmark mode)
    private final ArrayList<Integer> promptHistory = new ArrayList<>();
    private int promptIdx;                                           // next landmark to ask for (index into LANDMARK_ORDER)
    private Button modeButton, skipButton;
    private CalibrationView view;
    private TextView help;
    private Button save, courtButton;
    private CourtModel.Type courtType = CourtModel.Type.FIBA;
    private CourtCalibration current;
    private int frameW, frameH;

    /** Camera screens are always dark. Asked for here, before the screen gets its colours: asked in onCreate it was too late,
     *  and with the app in light mode the pop-up menu came out white with white words. */
    @Override
    protected void attachBaseContext(Context base) {
        getDelegate().setLocalNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        super.attachBaseContext(base);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_calibration);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        Intent in = getIntent();
        courtType = CourtModel.Type.fromName(in.getStringExtra(EXTRA_COURT));
        Bitmap bitmap = null;
        String path = in.getStringExtra(EXTRA_IMAGE);
        if (path != null) bitmap = BitmapFactory.decodeFile(path);
        if (bitmap == null) bitmap = demoPicture(courtType);                       // also the fallback if the file is missing
        frameW = bitmap.getWidth();
        frameH = bitmap.getHeight();

        view = findViewById(R.id.calibrationView);
        help = findViewById(R.id.calibrationHelp);
        save = findViewById(R.id.calibSave);
        courtButton = findViewById(R.id.calibCourt);
        modeButton = findViewById(R.id.calibMode);
        skipButton = findViewById(R.id.calibSkip);
        view.setImage(bitmap);
        view.setListener(this::onMarkersChanged);
        findViewById(R.id.calibUndo).setOnClickListener(v -> {
            if (landmarkMode && view.points().isEmpty() && promptIdx > 0) {          // only skips so far: take the last skip back
                promptIdx--;
                update(view.points());
            } else {
                view.removeLastPoint();
            }
        });
        modeButton.setOnClickListener(v -> {
            landmarkMode = !landmarkMode;
            ids.clear();
            promptHistory.clear();
            promptIdx = 0;
            view.clearPoints();                                                       // also refreshes the screen
        });
        findViewById(R.id.calibRetake).setOnClickListener(v -> {
            setResult(RESULT_FIRST_USER);                            // MainActivity goes back to the live camera with the shutter
            finish();
        });
        skipButton.setOnClickListener(v -> {
            if (promptIdx < LANDMARK_ORDER.length) promptIdx++;
            update(view.points());
        });
        findViewById(R.id.calibCancel).setOnClickListener(v -> finish());
        courtButton.setOnClickListener(v -> {
            courtType = courtType.next();
            update(view.points());
        });
        save.setOnClickListener(v -> {
            if (current == null) return;
            double[][] taps = current.taps();
            double[] flat = new double[2 * taps.length];
            for (int i = 0; i < taps.length; i++) {
                flat[2 * i] = taps[i][0];
                flat[2 * i + 1] = taps[i][1];
            }
            setResult(RESULT_OK, new Intent().putExtra(RESULT_TAPS, flat).putExtra(RESULT_LANDMARKS, current.landmarkIds())
                    .putExtra(EXTRA_FRAME_W, frameW)
                    .putExtra(EXTRA_FRAME_H, frameH).putExtra(EXTRA_COURT, courtType.name())
                    .putExtra(EXTRA_OFFSET_X, in.getDoubleExtra(EXTRA_OFFSET_X, 0))
                    .putExtra(EXTRA_OFFSET_Y, in.getDoubleExtra(EXTRA_OFFSET_Y, 0)));
            finish();
        });
        update(view.points());
    }

    /** A marker was placed, moved or removed: keep the landmark list in step, then refresh. */
    private void onMarkersChanged(List<double[]> pts) {
        if (landmarkMode) {
            while (pts.size() > ids.size() && promptIdx < LANDMARK_ORDER.length) {             // a new marker = the landmark being asked for
                promptHistory.add(promptIdx);
                ids.add(LANDMARK_ORDER[promptIdx]);
                promptIdx++;
            }
            while (pts.size() < ids.size()) {                                                  // undo: ask for that landmark again
                ids.remove(ids.size() - 1);
                promptIdx = promptHistory.remove(promptHistory.size() - 1);
            }
        }
        update(pts);
    }

    /** Instructions, the court lines and the Save button follow the markers. */
    private void update(List<double[]> pts) {
        courtButton.setText("Court: " + courtType.label());
        modeButton.setText(landmarkMode ? "Mode: any landmarks I can see" : "Mode: the 4 key corners");
        skipButton.setVisibility(landmarkMode ? android.view.View.VISIBLE : android.view.View.GONE);
        current = null;
        view.setCalibration(null);
        save.setEnabled(false);
        help.setTextColor(Color.WHITE);
        boolean more = landmarkMode ? promptIdx < LANDMARK_ORDER.length : pts.size() < 4;
        view.setMaxPoints(landmarkMode ? ids.size() + (more ? 1 : 0) : 4, !landmarkMode);
        String ask = "";
        if (more) {
            ask = landmarkMode
                    ? "Tap #" + (pts.size() + 1) + ": the " + CourtModel.LANDMARK_NAMES[LANDMARK_ORDER[promptIdx]]
                    + ".\n(LEFT and RIGHT as seen by a player at the free-throw line facing the basket. Not in the picture? Tap \"Can't see it\".)"
                    : STEPS[pts.size()] + "\nThe whole key must be visible. Drag a marker to move it.";
        }
        int needed = landmarkMode ? 4 : 4;
        if (pts.size() < needed) {
            help.setText(more ? ask : "Fewer than 4 landmarks were tapped. Undo to tap more.");
            return;
        }
        double[][] taps = new double[pts.size()][];
        for (int i = 0; i < taps.length; i++) taps[i] = pts.get(i);
        try {
            if (landmarkMode) {
                int[] idArr = new int[ids.size()];
                for (int i = 0; i < idArr.length; i++) idArr[i] = ids.get(i);
                current = CourtCalibration.createFromLandmarks(courtType, frameW, frameH, idArr, taps);
            } else {
                current = CourtCalibration.create(courtType, frameW, frameH, taps);
            }
            view.setCalibration(current);
            help.setText("Do the GREEN lines sit on the real court lines (key, free-throw line, 3-point line)? "
                    + "If not, drag a marker, or check the court type. Then Save."
                    + (more && landmarkMode ? "\nMore landmarks make it more exact: " + ask.split("\\.\\n")[0] : ""));
            save.setEnabled(true);
        } catch (IllegalArgumentException e) {
            help.setTextColor(Color.rgb(255, 120, 110));
            help.setText(e.getMessage() + (more && landmarkMode ? "\n" + ask : ""));
        }
    }

    /** A made-up picture of a court seen from the court (for trying the screen without a real picture). */
    static Bitmap demoPicture(CourtModel.Type type) {
        int w = 640, h = 480;
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(Color.rgb(120, 92, 62));                                           // wooden floor
        CourtModel court = new CourtModel(type);
        // Key corners (A, B, C, D) as a camera in front of the key would see them.
        double[][] picture = {{405, 255}, {235, 255}, {150, 400}, {490, 400}};
        Homography toPicture = Homography.fromPoints(court.keyCorners(), picture);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(4);
        line.setColor(Color.rgb(240, 240, 235));
        // Draw only the part of the court in front of this imaginary camera: further out, the lines would pass the
        // camera's own level and be drawn upside down above the horizon.
        double drawUpTo = 5.6;
        for (List<double[]> l : court.lines()) {
            Path p = new Path();
            boolean penDown = false;
            for (double[] pt : l) {
                if (pt[1] > drawUpTo) {
                    penDown = false;
                    continue;
                }
                double[] q = toPicture.apply(pt[0], pt[1]);
                if (penDown) {
                    p.lineTo((float) q[0], (float) q[1]);
                } else {
                    p.moveTo((float) q[0], (float) q[1]);
                    penDown = true;
                }
            }
            c.drawPath(p, line);
        }
        return b;
    }
}
