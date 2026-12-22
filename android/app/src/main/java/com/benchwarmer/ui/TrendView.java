package com.benchwarmer.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

import androidx.core.content.ContextCompat;

import com.benchwarmer.R;

/**
 * Accuracy per session as bars (0 to 100 %), oldest on the left. Tap or drag across it to pick a session; the picked bar is orange
 * and carries its value, and the listener shows that session above.
 */
public class TrendView extends View {

    public interface OnPick {
        void onPick(int index);
    }

    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(), label = new Paint(Paint.ANTI_ALIAS_FLAG),
            axis = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final float dp;
    private float[] values = new float[0];
    private int selected = -1;
    private float grow = 1f;
    private float downX;
    private OnPick listener;

    public TrendView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
        grid.setColor(ContextCompat.getColor(context, R.color.court_line));
        grid.setStrokeWidth(dp);
        label.setColor(ContextCompat.getColor(context, R.color.white));
        label.setTextSize(14 * dp);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        axis.setColor(ContextCompat.getColor(context, R.color.text_muted));
        axis.setTextSize(11 * dp);
    }

    public void setOnPick(OnPick listener) {
        this.listener = listener;
    }

    /** @param percents one value per session, oldest first; the newest is picked to begin with */
    public void setValues(float[] percents) {
        values = percents;
        selected = percents.length - 1;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(700);
        a.setInterpolator(new DecelerateInterpolator());
        a.addUpdateListener(v -> {
            grow = (float) v.getAnimatedValue();
            invalidate();
        });
        a.start();
        describe();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float axisWidth = 30 * dp, top = 20 * dp, bottom = getHeight() - 2 * dp, height = bottom - top;
        for (int tick = 0; tick <= 100; tick += 50) {
            float y = bottom - height * tick / 100f;
            canvas.drawLine(axisWidth, y, getWidth(), y, grid);
            if (tick > 0) canvas.drawText(tick + "%", 0, y + 4 * dp, axis);
        }
        if (values.length == 0) return;
        float slot = (getWidth() - axisWidth) / Math.max(values.length, 6);       // few sessions: bars stay slim
        float width = Math.min(slot - 2 * dp, 26 * dp);
        for (int i = 0; i < values.length; i++) {
            float cx = axisWidth + slot * (i + 0.5f);
            float h = height * values[i] / 100f * grow;
            bar.setColor(ContextCompat.getColor(getContext(), i == selected ? R.color.ball_orange : R.color.bar_idle));
            rect.set(cx - width / 2, bottom - Math.max(h, 2 * dp), cx + width / 2, bottom);
            float r = Math.min(4 * dp, rect.height() / 2);
            path.reset();
            path.addRoundRect(rect, new float[]{r, r, r, r, 0, 0, 0, 0}, Path.Direction.CW);   // rounded at the data end only
            canvas.drawPath(path, bar);
            if (i == selected) canvas.drawText(Math.round(values[i]) + "%", cx, rect.top - 5 * dp, label);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                return true;
            case MotionEvent.ACTION_MOVE:
                // A sideways drag belongs to the chart: stop the page from scrolling with it.
                if (Math.abs(event.getX() - downX) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                    pickAt(event.getX());
                }
                return true;
            case MotionEvent.ACTION_UP:
                pickAt(event.getX());
                performClick();
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void pickAt(float x) {
        if (values.length == 0) return;
        float axisWidth = 30 * dp, slot = (getWidth() - axisWidth) / Math.max(values.length, 6);
        int i = Math.max(0, Math.min(values.length - 1, (int) ((x - axisWidth) / slot)));
        if (i == selected) return;
        selected = i;
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        invalidate();
        describe();
        if (listener != null) listener.onPick(i);
    }

    private void describe() {
        setContentDescription(selected < 0 ? "No sessions" : "Accuracy chart, session " + (selected + 1) + " of " + values.length
                + ", " + Math.round(values[selected]) + " percent");
    }
}
