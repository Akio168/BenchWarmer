package com.benchwarmer.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.core.content.ContextCompat;

import com.benchwarmer.R;

/**
 * The loading screen: the ball drops into the h-shaped chair, squashes, hops once and settles, while the chair warms up from the floor
 * to the seat. Then it fades away. A tap skips it. All drawn with Canvas in the logo's own 108 x 108 coordinates.
 */
public class LoadingView extends View {

    private static final long LENGTH_MS = 1700;

    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), warm = new Paint(Paint.ANTI_ALIAS_FLAG),
            ball = new Paint(Paint.ANTI_ALIAS_FLAG), seam = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path chair = new Path(), seams = new Path();
    private final Drawable wordmark;
    private final float dp;
    private float t;                                  // 0 at the start of the animation, 1 at the end
    private ValueAnimator animator;

    public LoadingView(Context context) {
        super(context);
        dp = context.getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{ink, warm}) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(10);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }
        ink.setColor(0xFFF4F0E6);
        warm.setColor(0xFFFFBC3D);
        ball.setColor(0xFFFFBC3D);
        seam.setColor(0xFF1C1B18);
        seam.setStyle(Paint.Style.STROKE);
        seam.setStrokeWidth(2.21f);
        seam.setStrokeCap(Paint.Cap.ROUND);
        text.setColor(0xFFA39E92);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(14 * dp);
        chair.moveTo(36, 33);
        chair.lineTo(36, 77);
        chair.moveTo(36, 58);
        chair.lineTo(63, 58);
        chair.arcTo(new RectF(54, 58, 72, 76), 270, 90);
        chair.lineTo(72, 77);
        seams.moveTo(46.24f, 46.5f);
        seams.quadTo(61.53f, 46.98f, 68.76f, 33.5f);
        seams.moveTo(51, 28.74f);
        seams.quadTo(64.48f, 35.97f, 64, 51.26f);
        wordmark = ContextCompat.getDrawable(context, R.drawable.wordmark_on_dark);
        setClickable(true);                           // swallow taps so nothing behind is pressed by accident
        setContentDescription("Loading BenchWarmer");
        setOnClickListener(v -> finish(0));
    }

    /** Plays once, then removes itself. */
    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(LENGTH_MS);
        animator.setInterpolator(new LinearInterpolator());       // each part below has its own timing
        animator.addUpdateListener(a -> {
            t = (float) a.getAnimatedValue();
            invalidate();
            if (t >= 1f) finish(150);
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }

    private void finish(long delayMs) {
        if (animator != null) animator.cancel();
        setClickable(false);
        animate().alpha(0f).setStartDelay(delayMs).setDuration(280).withEndAction(() -> {
            if (getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) getParent()).removeView(this);
        }).start();
    }

    /** 0 before {@code from}, 1 after {@code to}, a straight line between. */
    private float part(float from, float to) {
        return Math.max(0f, Math.min(1f, (t - from) / (to - from)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xFF121210);
        float w = getWidth(), h = getHeight();
        float unit = 2.4f * dp;                       // one logo unit
        canvas.save();
        canvas.translate(w / 2f - 54 * unit, h * 0.40f - 54 * unit);
        canvas.scale(unit, unit);

        canvas.drawPath(chair, ink);
        float heat = part(0.45f, 0.85f);              // warmth rises from the floor (y 82) to the seat (y 53)
        if (heat > 0) {
            canvas.save();
            canvas.clipRect(0, 82 - 29 * heat, 108, 108);
            canvas.drawPath(chair, warm);
            canvas.restore();
        }

        float fall = part(0f, 0.35f), squash = (float) Math.sin(Math.PI * part(0.35f, 0.5f));
        float hop = (float) Math.sin(Math.PI * part(0.5f, 0.78f));
        float dy = -95 * (1 - fall * fall) - 14 * hop;             // falls faster and faster, then one small hop
        canvas.translate(0, dy);
        canvas.scale(1 + 0.22f * squash, 1 - 0.22f * squash, 57.5f, 53);        // flattens around its bottom point
        canvas.drawCircle(57.5f, 40, 13, ball);
        canvas.drawPath(seams, seam);
        canvas.restore();

        int alpha = (int) (255 * part(0.3f, 0.6f));
        int markW = (int) (232 * dp), markH = (int) (32.5f * dp), top = (int) (h * 0.58f);
        wordmark.setBounds((int) (w - markW) / 2, top, (int) (w + markW) / 2, top + markH);
        wordmark.setAlpha(alpha);
        wordmark.draw(canvas);
        text.setAlpha(alpha);
        canvas.drawText("Warming the bench...", w / 2f, h * 0.86f, text);
    }
}
