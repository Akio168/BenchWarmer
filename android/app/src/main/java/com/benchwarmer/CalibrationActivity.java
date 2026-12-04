package com.benchwarmer;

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
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.shots.CourtCalibration;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.shots.Homography;
import com.benchwarmer.ui.CalibrationView;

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
            RESULT_TAPS = "taps";

    private static final String[] STEPS = {
            "1/4  Tap a corner of the KEY (the painted box under the basket) where it meets the BASELINE, the line under the basket.",
            "2/4  Tap the OTHER corner of the key on the baseline.",
            "3/4  Tap the free-throw-line corner of the key on the same side as tap 2.",
            "4/4  Tap the free-throw-line corner of the key on the same side as tap 1."};

    private CalibrationView view;
    private TextView help;
    private Button save, courtButton;
    private CourtModel.Type courtType = CourtModel.Type.FIBA;
    private CourtCalibration current;
    private int frameW, frameH;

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
        view.setImage(bitmap);
        view.setListener(this::update);
        findViewById(R.id.calibUndo).setOnClickListener(v -> view.removeLastPoint());
        findViewById(R.id.calibCancel).setOnClickListener(v -> finish());
        courtButton.setOnClickListener(v -> {
            courtType = courtType.next();
            update(view.points());
        });
        save.setOnClickListener(v -> {
            if (current == null) return;
            double[][] taps = current.taps();
            double[] flat = new double[8];
            for (int i = 0; i < 4; i++) {
                flat[2 * i] = taps[i][0];
                flat[2 * i + 1] = taps[i][1];
            }
            setResult(RESULT_OK, new Intent().putExtra(RESULT_TAPS, flat).putExtra(EXTRA_FRAME_W, frameW)
                    .putExtra(EXTRA_FRAME_H, frameH).putExtra(EXTRA_COURT, courtType.name())
                    .putExtra(EXTRA_OFFSET_X, in.getDoubleExtra(EXTRA_OFFSET_X, 0))
                    .putExtra(EXTRA_OFFSET_Y, in.getDoubleExtra(EXTRA_OFFSET_Y, 0)));
            finish();
        });
        update(view.points());
    }

    /** Instructions, the court lines and the Save button follow the markers. */
    private void update(List<double[]> pts) {
        courtButton.setText("Court: " + courtType.label());
        current = null;
        view.setCalibration(null);
        save.setEnabled(false);
        help.setTextColor(Color.WHITE);
        if (pts.size() < 4) {
            help.setText(STEPS[pts.size()] + "\nThe whole key must be visible. Drag a marker to move it.");
            return;
        }
        double[][] taps = new double[4][];
        for (int i = 0; i < 4; i++) taps[i] = pts.get(i);
        try {
            current = CourtCalibration.create(courtType, frameW, frameH, taps);
            view.setCalibration(current);
            help.setText("Do the GREEN lines sit on the real court lines (key, free-throw line, 3-point line)? "
                    + "If not, drag a marker, or check the court type. Then Save.");
            save.setEnabled(true);
        } catch (IllegalArgumentException e) {
            help.setTextColor(Color.rgb(255, 120, 110));
            help.setText(e.getMessage());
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
