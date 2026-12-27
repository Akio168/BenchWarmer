package com.benchwarmer.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.R;

/**
 * What the two drawings of the set-up guide share: which step is showing, how long it has been showing (that drives all
 * movement), and drawing in "design units" (360 across, whatever the screen's size).
 */
abstract class GuideArt extends View {

    protected final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    protected final Path path = new Path();
    private final float designHeight;
    private long since;
    private float fixedAt = -1;                 // screenshots: show this moment and stand still
    protected int step;

    GuideArt(Context context, AttributeSet attrs, float designHeight) {
        super(context, attrs);
        this.designHeight = designHeight;
    }

    public void show(int step, float fixedSeconds) {
        this.step = step;
        fixedAt = fixedSeconds;
        since = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        setMeasuredDimension(width, Math.round(width * designHeight / 360f));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        // Phones with animations switched off get the finished picture.
        boolean still = fixedAt >= 0 || !ValueAnimator.areAnimatorsEnabled();
        float t = fixedAt >= 0 ? fixedAt : still ? 100 : (SystemClock.uptimeMillis() - since) / 1000f;
        canvas.save();
        canvas.scale(getWidth() / 360f, getWidth() / 360f);
        draw(canvas, t);
        canvas.restore();
        if (!still) postInvalidateOnAnimation();
    }

    abstract void draw(Canvas canvas, float t);

    protected static float clamp(float x) {
        return Math.max(0, Math.min(1, x));
    }

    /** 0 to 1, quick at first and slowing down. */
    protected static float ease(float x) {
        float rest = 1 - clamp(x);
        return 1 - rest * rest * rest;
    }

    protected int color(int id) {
        return getContext().getColor(id);
    }

    protected void fill(int color) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    protected void stroke(int color, float width) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(color);
    }

    protected void box(Canvas canvas, float x, float y, float w, float h, float radius, int color) {
        fill(color);
        canvas.drawRoundRect(new RectF(x, y, x + w, y + h), radius, radius, paint);
    }

    protected void text(Canvas canvas, String s, float x, float y, float size, int color, boolean bold, Paint.Align align) {
        fill(color);
        paint.setTextSize(size);
        paint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        paint.setTextAlign(align);
        canvas.drawText(s, x, y, paint);
    }
}
