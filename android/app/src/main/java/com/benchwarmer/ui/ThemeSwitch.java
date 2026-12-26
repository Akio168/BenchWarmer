package com.benchwarmer.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.OvershootInterpolator;

import androidx.core.graphics.ColorUtils;

/**
 * The light / dark switch: a pill with a round thumb that slides between a sun and a crescent moon. While it slides, the sun's rays
 * pull in and turn, a "bite" moves across the disc to make the moon, and small stars fade in on the track.
 * "night" runs from 0 (day) to 1 (night). The colours are fixed here (not from the theme) so the slide can finish before the screen
 * is redrawn in the new theme.
 */
public class ThemeSwitch extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path disc = new Path(), bite = new Path();
    private final RectF track = new RectF();
    private final float dp;
    private float night;
    private boolean sliding;

    public ThemeSwitch(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = context.getResources().getDisplayMetrics().density;
        setClickable(true);
        setFocusable(true);
    }

    /** Shows a state at once, without animation. */
    public void setNight(boolean on) {
        night = on ? 1f : 0f;
        describe(on);
        invalidate();
    }

    /** Slides to the other state, then calls {@code done}. Taps during the slide are ignored. */
    public void slideTo(boolean on, Runnable done) {
        if (sliding) return;
        sliding = true;
        describe(on);
        ValueAnimator a = ValueAnimator.ofFloat(night, on ? 1f : 0f);
        a.setDuration(420);
        a.setInterpolator(new OvershootInterpolator(0.9f));
        a.addUpdateListener(v -> {
            night = (float) v.getAnimatedValue();
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                sliding = false;
                done.run();
            }
        });
        a.start();
    }

    private void describe(boolean on) {
        setContentDescription(on ? "Dark mode, tap for light" : "Light mode, tap for dark");     // read by screen readers
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(resolveSize((int) (76 * dp), widthSpec), resolveSize((int) (48 * dp), heightSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = 40 * dp, top = (getHeight() - h) / 2f;      // the pill is 40 dp, the touch area 48 dp
        float t = Math.max(0f, Math.min(1f, night));                          // the overshoot only moves the thumb
        track.set(0, top, w, top + h);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ColorUtils.blendARGB(0xFFE0E0E6, 0xFF2C2C2E, t));
        canvas.drawRoundRect(track, h / 2f, h / 2f, paint);

        // stars, on the side the thumb has left
        paint.setColor(ColorUtils.setAlphaComponent(0xFFFFFFFF, (int) (220 * t)));
        canvas.drawCircle(w * 0.18f, top + h * 0.36f, 1.6f * dp, paint);
        canvas.drawCircle(w * 0.31f, top + h * 0.62f, 1.1f * dp, paint);
        canvas.drawCircle(w * 0.40f, top + h * 0.28f, 0.9f * dp, paint);

        float r = h / 2f - 4 * dp;
        float cx = h / 2f + (w - h) * night, cy = top + h / 2f;
        paint.setColor(ColorUtils.blendARGB(0xFF111113, 0xFFF2F2F7, t));
        canvas.drawCircle(cx, cy, r, paint);

        int icon = ColorUtils.blendARGB(0xFFFFFFFF, 0xFF111113, t);
        paint.setColor(icon);
        float core = r * (0.34f + 0.24f * t);                                  // sun disc grows into the moon
        disc.reset();
        disc.addCircle(cx, cy, core, Path.Direction.CW);
        bite.reset();
        float away = core * (2.4f - 1.75f * t);                                // the bite comes in from the upper right
        bite.addCircle(cx + away * 0.75f, cy - away * 0.66f, core * 0.95f, Path.Direction.CW);
        disc.op(bite, Path.Op.DIFFERENCE);
        canvas.drawPath(disc, paint);

        float rays = 1f - t;                                                   // eight rays that pull in and turn
        if (rays > 0.02f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * dp * rays);
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < 8; i++) {
                double angle = Math.PI / 4 * i + t * Math.PI / 2;
                float from = r * 0.55f, to = r * (0.55f + 0.19f * rays);
                canvas.drawLine(cx + (float) Math.cos(angle) * from, cy + (float) Math.sin(angle) * from,
                        cx + (float) Math.cos(angle) * to, cy + (float) Math.sin(angle) * to, paint);
            }
        }
    }
}
