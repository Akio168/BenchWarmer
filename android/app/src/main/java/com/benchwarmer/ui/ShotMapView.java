package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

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
        floorPaint.setColor(Color.rgb(34, 45, 40));
        keyPaint.setColor(Color.rgb(52, 70, 62));
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2 * dp);
        linePaint.setColor(Color.argb(230, 235, 235, 235));
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        madePaint.setColor(Color.rgb(60, 220, 90));
        missPaint.setStyle(Paint.Style.STROKE);
        missPaint.setStrokeWidth(3 * dp);
        missPaint.setStrokeCap(Paint.Cap.ROUND);
        missPaint.setColor(Color.rgb(240, 80, 70));
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(1.5f * dp);
        ringPaint.setColor(Color.argb(200, 0, 0, 0));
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
        float pad = 10 * dp;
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
        float r = 7 * dp;
        for (ShotMapStats.Spot s : spots) {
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
