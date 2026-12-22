package com.benchwarmer.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.core.content.ContextCompat;

import com.benchwarmer.R;

/** A ring that fills up to the session's accuracy, with the percentage in the middle. */
public class RingView extends View {

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float stroke;
    private float shown;                // the value on screen now, 0-100 (moves towards the target)
    private ValueAnimator animator;

    public RingView(Context context, AttributeSet attrs) {
        super(context, attrs);
        stroke = 10 * getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{track, arc}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(stroke);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
        track.setColor(ContextCompat.getColor(context, R.color.court_line));
        arc.setColor(ContextCompat.getColor(context, R.color.accent_green));
        text.setColor(ContextCompat.getColor(context, R.color.white));
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));      // scoreboard numbers
    }

    /** Sweeps from the value shown now to {@code percent}. (The system's "animations off" setting makes this instant.) */
    public void setPercent(double percent) {
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(shown, (float) percent);
        animator.setDuration(600);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            shown = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
        setContentDescription(Math.round(percent) + " percent made");
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float size = Math.min(getWidth(), getHeight());
        float left = (getWidth() - size) / 2f, top = (getHeight() - size) / 2f;
        box.set(left + stroke / 2, top + stroke / 2, left + size - stroke / 2, top + size - stroke / 2);
        canvas.drawArc(box, 0, 360, false, track);
        if (shown > 0) canvas.drawArc(box, -90, 3.6f * shown, false, arc);
        text.setTextSize(size * 0.3f);
        canvas.drawText(Math.round(shown) + "%", box.centerX(), box.centerY() - (text.ascent() + text.descent()) / 2, text);
    }
}
