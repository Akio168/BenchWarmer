package com.benchwarmer.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.SystemClock;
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
 * The loading screen. With pictures of a recorded shot ({@link #setClip}) it plays them, blurred and darkened, behind the wordmark.
 * Without any: the ball drops into the h-shaped chair, squashes, hops once and settles, while the chair warms up from the floor to
 * the seat (drawn in the logo's own 108 x 108 coordinates). Then it fades away. A tap skips it.
 */
public class LoadingView extends View {

    private static final long LENGTH_MS = 2200, WAIT_MS = 500;
    private static final long FRAME_MS = 140;         // about the real gap between saved pictures
    private static final long CLIP_MS = 1800;         // a long clip plays faster, so that it ends before the screen does

    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), warm = new Paint(Paint.ANTI_ALIAS_FLAG),
            ball = new Paint(Paint.ANTI_ALIAS_FLAG), seam = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path chair = new Path(), seams = new Path();
    private final Drawable wordmark;
    private final float dp;
    private float t;                                  // 0 at the start of the animation, 1 at the end
    private ValueAnimator animator;
    private Bitmap[] clip;                            // null = no shot pictures on this phone
    private boolean started;                          // the animation waits a moment for the pictures, the name is there at once
    private final Runnable giveUp = () -> start(null);
    private long clipStartMs;
    private final Paint photo = new Paint(Paint.FILTER_BITMAP_FLAG), scrim = new Paint();
    private final Rect screen = new Rect();

    public LoadingView(Context context) {
        super(context);
        text.setTypeface(Fonts.body(context));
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
        photo.setColorFilter(new LightingColorFilter(0xFFE8C8, 0));          // a warm tint, like the brand's amber light
        setClickable(true);                           // swallow taps so nothing behind is pressed by accident
        setContentDescription("Loading BenchWarmer");
        setOnClickListener(v -> finish(0));
    }

    /** The shot to play behind the wordmark, or null if there is none; it arrives from a background thread. */
    public void setClip(Bitmap[] frames) {
        if (!started) start(frames);                  // too late is ignored: the clip is kept for the next start
    }

    private void start(Bitmap[] frames) {
        started = true;
        removeCallbacks(giveUp);
        clip = frames;
        clipStartMs = SystemClock.uptimeMillis();
        if (animator != null) animator.start();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        screen.set(0, 0, w, h);
        // nearly clear at the top, almost the background colour from just below the middle, so the words are easy to read
        scrim.setShader(new LinearGradient(0, 0, 0, h, new int[]{0x55121210, 0x55121210, 0xE6121210, 0xF2121210},
                new float[]{0f, 0.45f, 0.72f, 1f}, Shader.TileMode.CLAMP));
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
        postDelayed(giveUp, WAIT_MS);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(giveUp);
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }

    private void finish(long delayMs) {
        started = true;
        removeCallbacks(giveUp);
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
        if (!started) {                               // a moment of plain background with the name
            drawWords(canvas, w, h, 1f);
            return;
        }
        if (clip != null) {
            long since = SystemClock.uptimeMillis() - clipStartMs;
            photo.setAlpha((int) Math.min(255, since * 255 / 250));           // fades in from the background colour
            canvas.drawBitmap(clip[(int) Math.min(clip.length - 1, since / Math.min(FRAME_MS, CLIP_MS / clip.length))], null, screen, photo);
            canvas.drawRect(screen, scrim);
            drawWords(canvas, w, h, 1f);
            return;
        }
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

        drawWords(canvas, w, h, 1f);
    }

    private void drawWords(Canvas canvas, float w, float h, float opacity) {
        int alpha = (int) (255 * opacity);
        int markW = (int) (232 * dp), markH = (int) (32.5f * dp), top = (int) (h * 0.72f);
        wordmark.setBounds((int) (w - markW) / 2, top, (int) (w + markW) / 2, top + markH);
        wordmark.setAlpha(alpha);
        wordmark.draw(canvas);
        text.setAlpha(alpha);
        canvas.drawText("Warming the bench...", w / 2f, h * 0.86f, text);
    }
}
