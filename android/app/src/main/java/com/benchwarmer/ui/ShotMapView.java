package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.R;

import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.shots.ShotMapStats;

import java.util.ArrayList;
import java.util.List;

/**
 * A half court seen from above, with one mark per shot: a green circle for a make, a red cross for a miss
 * (two different shapes, so it doesn't rely on colour alone). The basket is at the bottom, the middle of the
 * court is up; +x is to the right (the same as {@link CourtModel}).
 */
public class ShotMapView extends View {

    /** How far up the court to draw, in metres from the basket (a bit past the 3-point arc). */
    private static final double SHOW_UP_TO = 9.8;

    private final Paint floorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint madePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint missPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    private CourtModel court = new CourtModel(CourtModel.Type.FIBA);
    private List<ShotMapStats.Spot> spots = new ArrayList<>();

    public ShotMapView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        floorPaint.setColor(context.getColor(R.color.court_floor));
        keyPaint.setColor(context.getColor(R.color.court_key));
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2 * dp);
        linePaint.setColor(context.getColor(R.color.court_lines));
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        madePaint.setColor(context.getColor(R.color.make));
        missPaint.setStyle(Paint.Style.STROKE);
        missPaint.setStrokeWidth(3 * dp);
        missPaint.setStrokeCap(Paint.Cap.ROUND);
        missPaint.setColor(context.getColor(R.color.miss));
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(1.5f * dp);
        ringPaint.setColor(Color.argb(200, 0, 0, 0));
    }

    private float reveal = 1f;                  // part of the shots drawn so far (for the start screen's drop-in)

    /** Makes the shots appear one after the other, in the order they were taken. */
    public void animateShots() {
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(800);
        a.addUpdateListener(v -> {
            reveal = (float) v.getAnimatedValue();
            invalidate();
        });
        a.start();
    }

    public void setData(CourtModel court, List<ShotMapStats.Spot> spots) {
        this.court = court;
        this.spots = spots;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        double xMin = -court.halfWidth, xMax = court.halfWidth;
        double yMin = court.baselineY(), yMax = Math.min(court.centreLineY(), SHOW_UP_TO);
        // The same view draws the full-screen map and the small pictures in the history list: marks and lines shrink with it.
        float shrink = Math.min(1f, getWidth() / (320 * dp));
        linePaint.setStrokeWidth(Math.max(1f, 2 * dp * shrink));
        missPaint.setStrokeWidth(Math.max(1.5f, 3 * dp * shrink));
        ringPaint.setStrokeWidth(Math.max(0.5f, 1.5f * dp * shrink));
        float pad = 10 * dp * shrink;
        float scale = (float) Math.min((getWidth() - 2 * pad) / (xMax - xMin), (getHeight() - 2 * pad) / (yMax - yMin));
        float left = (getWidth() - (float) (xMax - xMin) * scale) / 2f;
        float bottom = getHeight() - pad;

        // Floor, then the key a little lighter.
        canvas.drawRect(left, bottom - (float) (yMax - yMin) * scale, left + (float) (xMax - xMin) * scale, bottom, floorPaint);
        Path key = new Path();
        double[][] k = court.keyCorners();
        for (int i = 0; i < 4; i++) {
            float px = map(k[i][0], xMin, left, scale), py = mapY(k[i][1], yMin, bottom, scale);
            if (i == 0) key.moveTo(px, py);
            else key.lineTo(px, py);
        }
        key.close();
        canvas.drawPath(key, keyPaint);

        // The lines (everything above SHOW_UP_TO is cut off by the clip).
        canvas.save();
        canvas.clipRect(left, bottom - (float) (yMax - yMin) * scale, left + (float) (xMax - xMin) * scale, bottom);
        for (List<double[]> line : court.lines()) {
            Path path = new Path();
            for (int i = 0; i < line.size(); i++) {
                float px = map(line.get(i)[0], xMin, left, scale), py = mapY(line.get(i)[1], yMin, bottom, scale);
                if (i == 0) path.moveTo(px, py);
                else path.lineTo(px, py);
            }
            canvas.drawPath(path, linePaint);
        }
        canvas.restore();

        // The shots.
        float r = Math.max(2.5f * dp, 7 * dp * shrink);
        for (ShotMapStats.Spot s : spots.subList(0, (int) Math.ceil(spots.size() * reveal))) {
            if (!court.isOnCourt(s.x, s.y) || s.y > yMax) continue;
            float px = map(s.x, xMin, left, scale), py = mapY(s.y, yMin, bottom, scale);
            if (s.made) {
                canvas.drawCircle(px, py, r, madePaint);
                canvas.drawCircle(px, py, r, ringPaint);
            } else {
                float c = r * 0.8f;
                canvas.drawLine(px - c, py - c, px + c, py + c, missPaint);
                canvas.drawLine(px - c, py + c, px + c, py - c, missPaint);
            }
        }
    }

    private static float map(double x, double xMin, float left, float scale) {
        return left + (float) (x - xMin) * scale;
    }

    private static float mapY(double y, double yMin, float bottom, float scale) {
        return bottom - (float) (y - yMin) * scale;
    }
}
