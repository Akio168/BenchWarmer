package com.benchwarmer.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import com.benchwarmer.R;
import com.benchwarmer.shots.CourtModel;
import com.benchwarmer.shots.ShotAreas;
import com.benchwarmer.shots.ShotMapStats;

import java.util.ArrayList;
import java.util.List;

/**
 * A half court seen from above, drawn like a scoresheet: thin lines, a green dot for a make, a red cross for a miss (two
 * shapes, so it does not rely on colour alone). The basket is at the bottom; +x is to the right.
 *
 * Small (the cards on the start screen) it only shows. With an {@link OnArea} listener it is the full map: a tap picks one
 * of the {@link ShotAreas} areas and the court zooms into it.
 */
public class ShotMapView extends View {

    /** Told which area was tapped; null when the tap returns to the whole court. */
    public interface OnArea {
        void onArea(ShotAreas.Area area);
    }

    public static final int ALL = 0, MAKES = 1, MISSES = 2;

    private static final double TOP = 8.6;              // how far up the court is drawn, metres from the basket
    private static final double MAX_NUDGE = 0.4;        // metres a mark may be moved so that it does not hide another

    private final Paint keyPaint = new Paint(Paint.ANTI_ALIAS_FLAG), areaPaint = new Paint(Paint.ANTI_ALIAS_FLAG),
            linePaint = new Paint(Paint.ANTI_ALIAS_FLAG), faintPaint = new Paint(Paint.ANTI_ALIAS_FLAG),
            rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG), madePaint = new Paint(Paint.ANTI_ALIAS_FLAG),
            missPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float dp;

    private CourtModel court = new CourtModel(CourtModel.Type.FIBA);
    private List<ShotMapStats.Spot> spots = new ArrayList<>();
    private List<ShotAreas.Area> areas = new ArrayList<>();      // of each spot, on the court it was taken on
    private ShotAreas.Area selected;
    private int filter = ALL;
    private OnArea listener;
    private float downX, downY;
    private float reveal = 1f;                                   // part of the shots drawn so far (the drop-in)

    private double[][] drawn;                                    // where each mark goes; null = work it out again
    private double[] view;                                       // the metres shown now: x from, x to, y from, y to
    private float scale, offsetX, offsetY;

    public ShotMapView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        keyPaint.setColor(context.getColor(R.color.surface_high));
        areaPaint.setColor(context.getColor(R.color.action));
        areaPaint.setAlpha(40);
        stroke(linePaint, context.getColor(R.color.text_muted));
        stroke(faintPaint, context.getColor(R.color.bar_idle));
        stroke(rimPaint, context.getColor(R.color.action));
        madePaint.setColor(context.getColor(R.color.make));
        stroke(missPaint, context.getColor(R.color.miss));
        missPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    private static void stroke(Paint p, int color) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setColor(color);
    }

    /** Shots from one court. */
    public void setData(CourtModel court, List<ShotMapStats.Spot> spots) {
        List<ShotAreas.Area> of = new ArrayList<>();
        for (ShotMapStats.Spot s : spots) of.add(ShotAreas.of(court, s.x, s.y));
        setData(court, spots, of);
    }

    /** Shots that may come from several courts: {@code areas} says which area each one is in. */
    public void setData(CourtModel drawAs, List<ShotMapStats.Spot> spots, List<ShotAreas.Area> areas) {
        this.court = drawAs;
        this.spots = spots;
        this.areas = areas;
        drawn = null;
        view = null;
        invalidate();
    }

    public void setOnArea(OnArea listener) {
        this.listener = listener;
    }

    public void setFilter(int which) {
        filter = which;
        invalidate();
    }

    /** Zooms into an area, or back to the whole court with null. */
    public void select(ShotAreas.Area area) {
        if (area == selected) return;
        selected = area;
        drawn = null;
        view = null;
        requestLayout();                                         // a zoomed court gets more height
        animate().cancel();
        setAlpha(0.3f);
        animate().alpha(1f).setDuration(250).start();
        invalidate();
    }

    /** Makes the shots appear one after the other, in the order they were taken. */
    public void animateShots() {
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(800);
        a.addUpdateListener(v -> {
            reveal = (float) v.getAnimatedValue();
            invalidate();
        });
        a.start();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        if (listener == null || MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) {
            super.onMeasure(widthSpec, heightSpec);
            return;
        }
        int width = MeasureSpec.getSize(widthSpec);
        double shape = (TOP - court.baselineY()) / (2 * court.halfWidth);
        int height = (int) (width * shape * (selected == null ? 1 : 1.45));
        // Held sideways, the width would give a court taller than the screen.
        setMeasuredDimension(width, Math.min(height, (int) (getResources().getDisplayMetrics().heightPixels * 0.7f)));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        drawn = null;
        view = null;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() == 0) return;
        // The same view draws the full-screen map and the small pictures: marks and lines shrink with it.
        float shrink = Math.min(1f, getWidth() / (320 * dp));
        frame();
        linePaint.setStrokeWidth(Math.max(1f, 1.4f * dp * shrink));
        faintPaint.setStrokeWidth(Math.max(0.5f, dp * shrink));
        rimPaint.setStrokeWidth(Math.max(1f, 1.8f * dp * shrink));
        float radius = Math.max(2.2f * dp, (selected != null ? 6f : 4.2f) * dp * shrink);
        missPaint.setStrokeWidth(Math.max(1.2f, radius * 0.45f));

        canvas.save();
        canvas.clipRect(0, 0, getWidth(), getHeight());
        drawCourt(canvas);
        if (drawn == null) place(radius);
        int count = (int) Math.ceil(spots.size() * reveal);
        for (int i = 0; i < count; i++) {
            ShotMapStats.Spot s = spots.get(i);
            if (!court.isOnCourt(s.x, s.y)) continue;            // a calibration error, not a place
            if (selected != null && areas.get(i) != selected) continue;
            if (filter == MAKES && !s.made || filter == MISSES && s.made) continue;
            float x = px(drawn[i][0]), y = py(drawn[i][1]);
            if (s.made) {
                canvas.drawCircle(x, y, radius, madePaint);
            } else {
                float c = radius * 0.85f;
                canvas.drawLine(x - c, y - c, x + c, y + c, missPaint);
                canvas.drawLine(x - c, y + c, x + c, y - c, missPaint);
            }
        }
        canvas.restore();
    }

    /** Works out which part of the court is shown, and the scale that fits it into the view. */
    private void frame() {
        if (view == null) {
            double x0 = -court.halfWidth, x1 = court.halfWidth, y0 = court.baselineY(), y1 = TOP;
            if (selected != null) {
                double[] b = areaBounds();
                // at least 5 m each way, so a few shots close together are not blown up out of proportion
                double cx = (b[0] + b[1]) / 2, cy = (b[2] + b[3]) / 2, w = Math.max(5, b[1] - b[0] + 1), h = Math.max(5, b[3] - b[2] + 1);
                x0 = cx - w / 2;
                x1 = cx + w / 2;
                y0 = cy - h / 2;
                y1 = cy + h / 2;
            }
            view = new double[]{x0, x1, y0, y1};
        }
        float pad = 8 * dp * Math.min(1f, getWidth() / (320 * dp));
        scale = (float) Math.min((getWidth() - 2 * pad) / (view[1] - view[0]), (getHeight() - 2 * pad) / (view[3] - view[2]));
        offsetX = (float) (getWidth() / 2f - (view[0] + view[1]) / 2 * scale);
        offsetY = (float) (getHeight() / 2f + (view[2] + view[3]) / 2 * scale);
    }

    /** The box around the selected area, found by sampling the drawn part of the court. */
    private double[] areaBounds() {
        double[] b = {Double.MAX_VALUE, -Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE};
        for (double x = -court.halfWidth; x <= court.halfWidth; x += 0.25) {
            for (double y = court.baselineY(); y <= TOP; y += 0.25) {
                if (ShotAreas.of(court, x, y) != selected) continue;
                b[0] = Math.min(b[0], x);
                b[1] = Math.max(b[1], x);
                b[2] = Math.min(b[2], y);
                b[3] = Math.max(b[3], y);
            }
        }
        return b;
    }

    /** Where each mark is drawn: kept on the court, and in the full map nudged apart. */
    private void place(float radius) {
        double[][] at = new double[spots.size()][];
        for (int i = 0; i < at.length; i++) {
            at[i] = new double[]{Math.max(-court.halfWidth + 0.1, Math.min(court.halfWidth - 0.1, spots.get(i).x)),
                    Math.max(court.baselineY() + 0.1, Math.min(TOP - 0.1, spots.get(i).y))};
        }
        drawn = at;
        if (listener == null) return;
        List<Integer> shown = new ArrayList<>();
        for (int i = 0; i < at.length; i++) {
            if (court.isOnCourt(spots.get(i).x, spots.get(i).y) && (selected == null || areas.get(i) == selected)) shown.add(i);
        }
        double[][] some = new double[shown.size()][];
        for (int i = 0; i < some.length; i++) some[i] = at[shown.get(i)];
        double[][] apart = ShotAreas.spread(some, (2 * radius + dp) / scale, MAX_NUDGE);
        for (int i = 0; i < some.length; i++) drawn[shown.get(i)] = apart[i];
    }

    private void drawCourt(Canvas canvas) {
        double base = court.baselineY(), half = court.halfWidth, ft = court.freeThrowY;
        path.reset();
        double[][] key = court.keyCorners();
        for (int i = 0; i < 4; i++) {
            if (i == 0) path.moveTo(px(key[i][0]), py(key[i][1]));
            else path.lineTo(px(key[i][0]), py(key[i][1]));
        }
        path.close();
        canvas.drawPath(path, keyPaint);
        if (selected != null) {                                  // tint the chosen area, square by square
            double step = 4 * dp / scale;
            for (double x = -half; x < half; x += step) {
                for (double y = base; y < TOP; y += step) {
                    if (ShotAreas.of(court, x + step / 2, y + step / 2) == selected) {
                        canvas.drawRect(px(x), py(y + step), px(x + step), py(y), areaPaint);
                    }
                }
            }
        }
        List<List<double[]>> lines = court.lines();              // outline, key, three-point, no-charge arc, rim, board
        for (int n = 0; n < lines.size(); n++) {
            Paint paint = n == 0 || n == 3 ? faintPaint : n == 4 ? rimPaint : linePaint;
            line(canvas, lines.get(n), paint);
        }
        List<double[]> circle = new ArrayList<>();               // the free-throw half circle
        for (int i = 0; i <= 24; i++) circle.add(new double[]{1.8 * Math.cos(Math.PI * i / 24), ft + 1.8 * Math.sin(Math.PI * i / 24)});
        line(canvas, circle, faintPaint);
        if (listener == null) return;
        for (int angle = 60; angle <= 120; angle += 60) {        // where the left, middle and right areas meet
            double c = Math.cos(Math.toRadians(angle)), s = Math.sin(Math.toRadians(angle));
            canvas.drawLine(px(4.35 * c), py(4.35 * s), px(TOP / s * c), py(TOP), faintPaint);
        }
    }

    private void line(Canvas canvas, List<double[]> points, Paint paint) {
        path.reset();
        for (int i = 0; i < points.size(); i++) {
            double y = Math.min(points.get(i)[1], TOP);
            if (i == 0) path.moveTo(px(points.get(i)[0]), py(y));
            else path.lineTo(px(points.get(i)[0]), py(y));
        }
        canvas.drawPath(path, paint);
    }

    private float px(double x) {
        return offsetX + (float) x * scale;
    }

    private float py(double y) {
        return offsetY - (float) y * scale;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (listener == null) return super.onTouchEvent(e);      // a small card: the card takes the tap
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            downY = e.getY();
            return true;
        }
        if (e.getActionMasked() != MotionEvent.ACTION_UP) return super.onTouchEvent(e);
        // a finger that travelled was a swipe, not a tap
        if (Math.hypot(e.getX() - downX, e.getY() - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) return true;
        performClick();
        ShotAreas.Area tapped = null;
        if (selected == null) {                                  // zoomed in, any tap goes back to the whole court
            double x = (e.getX() - offsetX) / scale, y = (offsetY - e.getY()) / scale;
            if (court.isOnCourt(x, y)) tapped = ShotAreas.of(court, x, y);
        }
        listener.onArea(tapped);
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
