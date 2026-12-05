package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.dribble.DribbleRound;
import com.benchwarmer.ml.DribblePipeline;

import java.util.Locale;

/**
 * Transparent layer on top of the (mirrored) front-camera preview: big dribble count, timer, dribbles per second, a green / red "live" light and a
 * marker on the ball.
 *
 * The preview of the FRONT camera is mirrored by CameraX (like a mirror) but the analysis picture, in which the ball position was found, is not.
 * So only when DRAWING the marker the x position is flipped; nothing else in the app uses the flipped coordinates.
 * The preview fills the view and is cropped at the edges (PreviewView "fillCenter"), so the same scale and offset are used here.
 */
public class DribbleOverlayView extends View {

    private final Paint bigPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint midPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private volatile DribblePipeline.FrameResult result;

    public DribbleOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = context.getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{bigPaint, midPaint, smallPaint}) {
            p.setColor(Color.WHITE);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            p.setShadowLayer(6 * dp, 0, 2 * dp, Color.argb(200, 0, 0, 0));
        }
        bigPaint.setTextSize(120 * dp);
        midPaint.setTextSize(44 * dp);
        smallPaint.setTextSize(22 * dp);
        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setStrokeWidth(4 * dp);
        markerPaint.setColor(Color.rgb(255, 160, 40));
    }

    /** Called from the UI thread with the newest result. */
    public void setResult(DribblePipeline.FrameResult r) {
        result = r;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        DribblePipeline.FrameResult r = result;
        float w = getWidth(), h = getHeight();
        if (r == null) return;
        float cx = w / 2f;

        // Ball marker, mirrored like the preview.
        if (!Double.isNaN(r.ballX) && r.frameWidth > 0) {
            float scale = Math.max(w / r.frameWidth, h / r.frameHeight);
            float offX = (w - r.frameWidth * scale) / 2f, offY = (h - r.frameHeight * scale) / 2f;
            float x = w - (offX + (float) r.ballX * scale);
            float y = offY + (float) r.ballY * scale;
            canvas.drawCircle(x, y, Math.max(12 * dp, (float) r.ballSize * scale / 2f), markerPaint);
        }

        // Live light and LIVE / DEAD label, top left: only while the round is running (otherwise "DEAD" would be misleading).
        if (r.state == DribbleRound.State.RUNNING) {
            lightPaint.setColor(r.live ? Color.rgb(46, 200, 100) : Color.rgb(230, 70, 60));
            canvas.drawCircle(36 * dp, 120 * dp, 14 * dp, lightPaint);
            smallPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(r.live ? "LIVE" : "DEAD", 58 * dp, 128 * dp, smallPaint);
            smallPaint.setTextAlign(Paint.Align.CENTER);
        }

        switch (r.state) {
            case READY:
                drawFitted(canvas, "Stand back, ball in view", cx, h * 0.35f, midPaint);
                drawFitted(canvas, "Tap a start button", cx, h * 0.35f + 52 * dp, smallPaint);
                break;
            case COUNTDOWN:
                drawFitted(canvas, String.format(Locale.US, "%.0f", r.secondsLeft), cx, h * 0.5f, bigPaint);
                break;
            case RUNNING:
                drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                drawFitted(canvas, String.format(Locale.US, "%.1f per second", r.rate), cx, h * 0.38f + 56 * dp, midPaint);
                drawFitted(canvas, String.format(Locale.US, "%.0f s", r.secondsLeft), w - 70 * dp, 80 * dp, midPaint);
                break;
            case DONE:
                drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                drawFitted(canvas, String.format(Locale.US, "dribbles - %.1f per second", r.averagePerSecond), cx, h * 0.38f + 56 * dp, midPaint);
                break;
        }
    }

    /**
     * Draws centred text and shrinks it if it would not fit on the screen (a portrait phone is only ~360 dp wide).
     * Paint.measureText(text) returns the width in pixels the text would take with the paint's CURRENT text size.
     * If that is wider than the room we have, the text size is scaled down by room / width for this one draw call and then restored,
     * so the same Paint objects are reused (no allocation while drawing).
     */
    private void drawFitted(Canvas canvas, String text, float x, float y, Paint paint) {
        float margin = 12 * dp;
        // Room left and right of the centre x, whichever side is tighter, minus the margin on that side.
        float room = 2f * (Math.min(x, getWidth() - x) - margin);
        float textWidth = paint.measureText(text);
        float originalSize = paint.getTextSize();
        if (room > 0 && textWidth > room) {
            paint.setTextSize(originalSize * room / textWidth);
        }
        canvas.drawText(text, x, y, paint);
        paint.setTextSize(originalSize);
    }
}
