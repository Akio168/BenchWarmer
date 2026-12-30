package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import com.benchwarmer.shots.CourtCalibration;

import java.util.ArrayList;
import java.util.List;

/**
 * Shows a frozen camera picture, FITTED into the view (the whole picture is visible, nothing cut off), and lets
 * the user place up to four numbered markers on it: tap to place, drag a marker to fine-tune it. While the finger
 * is down a magnifier (a round window with 4x zoom and a crosshair) shows what is under the finger.
 * Once a calibration exists, the court's lines are drawn over the picture so the user can check that they sit
 * on the real lines.
 */
public class CalibrationView extends View {

    public interface Listener {
        /** The markers changed (placed, moved or removed). Points are in picture pixels. */
        void onPointsChanged(List<double[]> points);
    }

    private int maxPoints = 4;                      // how many markers may be placed now
    private boolean closedShape = true;             // draw the quadrilateral outline (only for the four key corners)

    private final Paint imagePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint quadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint loupeBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    private Bitmap bitmap;
    private final List<double[]> points = new ArrayList<>();
    private CourtCalibration calibration;
    private Listener listener;
    private int dragging = -1;
    private float touchX, touchY;

    public CalibrationView(Context context, AttributeSet attrs) {
        super(context, attrs);
        textPaint.setTypeface(Fonts.score(context));
        dp = getResources().getDisplayMetrics().density;
        markerPaint.setStyle(Paint.Style.FILL);
        textPaint.setColor(Color.BLACK);
        textPaint.setTextSize(13 * dp);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2 * dp);
        linePaint.setColor(Color.argb(235, 80, 255, 120));
        quadPaint.setStyle(Paint.Style.STROKE);
        quadPaint.setStrokeWidth(1.5f * dp);
        quadPaint.setColor(Color.argb(200, 255, 214, 80));
        loupeBorder.setStyle(Paint.Style.STROKE);
        loupeBorder.setStrokeWidth(3 * dp);
        loupeBorder.setColor(Color.WHITE);
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setImage(Bitmap b) {
        bitmap = b;
        invalidate();
    }

    /** The court lines to draw over the picture (null = none). */
    public void setCalibration(CourtCalibration c) {
        calibration = c;
        invalidate();
    }

    /** How many markers may be placed (4 for the key corners; more when tapping landmarks). */
    public void setMaxPoints(int n, boolean closedShape) {
        maxPoints = n;
        this.closedShape = closedShape;
        invalidate();
    }

    public void clearPoints() {
        points.clear();
        changed();
    }

    public List<double[]> points() {
        return new ArrayList<>(points);
    }

    public void removeLastPoint() {
        if (!points.isEmpty()) {
            points.remove(points.size() - 1);
            changed();
        }
    }

    private void changed() {
        invalidate();
        if (listener != null) listener.onPointsChanged(points());
    }

    // ---- coordinates: picture pixels <-> view pixels (the picture is fitted into the view) ----------------

    private float fit() {
        return Math.min(getWidth() / (float) bitmap.getWidth(), getHeight() / (float) bitmap.getHeight());
    }

    private float offX() {
        return (getWidth() - bitmap.getWidth() * fit()) / 2f;
    }

    private float offY() {
        return (getHeight() - bitmap.getHeight() * fit()) / 2f;
    }

    private float toViewX(double u) {
        return offX() + (float) u * fit();
    }

    private float toViewY(double v) {
        return offY() + (float) v * fit();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bitmap == null) return false;
        touchX = e.getX();
        touchY = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                dragging = nearestMarker(touchX, touchY, 36 * dp);
                if (dragging < 0 && points.size() < maxPoints && insidePicture(touchX, touchY)) {
                    points.add(new double[]{(touchX - offX()) / fit(), (touchY - offY()) / fit()});
                    dragging = points.size() - 1;
                    changed();
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (dragging >= 0) {
                    double u = Math.max(0, Math.min(bitmap.getWidth(), (touchX - offX()) / fit()));
                    double v = Math.max(0, Math.min(bitmap.getHeight(), (touchY - offY()) / fit()));
                    points.set(dragging, new double[]{u, v});
                    changed();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = -1;
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private boolean insidePicture(float x, float y) {
        return x >= offX() && x <= offX() + bitmap.getWidth() * fit() && y >= offY() && y <= offY() + bitmap.getHeight() * fit();
    }

    private int nearestMarker(float x, float y, float maxDist) {
        int best = -1;
        double bestD = maxDist;
        for (int i = 0; i < points.size(); i++) {
            double d = Math.hypot(toViewX(points.get(i)[0]) - x, toViewY(points.get(i)[1]) - y);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) return;
        float fit = fit(), ox = offX(), oy = offY();
        RectF dst = new RectF(ox, oy, ox + bitmap.getWidth() * fit, oy + bitmap.getHeight() * fit);
        canvas.drawBitmap(bitmap, null, dst, imagePaint);

        // Court lines from the calibration, clipped to the picture.
        if (calibration != null) {
            canvas.save();
            canvas.clipRect(dst);
            for (List<double[]> line : calibration.linesInImage()) {
                Path path = new Path();
                for (int i = 0; i < line.size(); i++) {
                    float x = toViewX(line.get(i)[0]), y = toViewY(line.get(i)[1]);
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                canvas.drawPath(path, linePaint);
            }
            canvas.restore();
        }

        // The four markers and the shape they form.
        if (points.size() > 1) {
            Path quad = new Path();
            for (int i = 0; i < points.size(); i++) {
                float x = toViewX(points.get(i)[0]), y = toViewY(points.get(i)[1]);
                if (i == 0) quad.moveTo(x, y);
                else quad.lineTo(x, y);
            }
            if (closedShape && points.size() == maxPoints) quad.close();
            canvas.drawPath(quad, quadPaint);
        }
        for (int i = 0; i < points.size(); i++) {
            float x = toViewX(points.get(i)[0]), y = toViewY(points.get(i)[1]);
            markerPaint.setColor(i == dragging ? Color.WHITE : Color.rgb(255, 214, 80));
            canvas.drawCircle(x, y, 11 * dp, markerPaint);
            canvas.drawText(String.valueOf(i + 1), x, y + 4.5f * dp, textPaint);
        }

        if (dragging >= 0) drawLoupe(canvas, points.get(dragging));
    }

    /** A round magnifier showing the picture around the marker, in the corner away from the finger. */
    private void drawLoupe(Canvas canvas, double[] p) {
        float radius = 62 * dp;
        float cx = touchX < getWidth() / 2f ? getWidth() - radius - 14 * dp : radius + 14 * dp;     // opposite side from the finger
        float cy = radius + 14 * dp;
        float zoom = 4f;                                                                            // 4x the displayed size
        float half = radius / (fit() * zoom);                                                       // picture pixels covered each side
        Rect src = new Rect((int) (p[0] - half), (int) (p[1] - half), (int) (p[0] + half), (int) (p[1] + half));
        Path circle = new Path();
        circle.addCircle(cx, cy, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(circle);
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(bitmap, src, new RectF(cx - radius, cy - radius, cx + radius, cy + radius), imagePaint);
        canvas.restore();
        canvas.drawCircle(cx, cy, radius, loupeBorder);
        Paint cross = loupeBorder;
        canvas.drawLine(cx - 10 * dp, cy, cx + 10 * dp, cy, cross);
        canvas.drawLine(cx, cy - 10 * dp, cx, cy + 10 * dp, cross);
    }
}
