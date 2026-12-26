package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.dribble.DribbleMode;
import com.benchwarmer.dribble.DribbleRound;
import com.benchwarmer.dribble.StarGame;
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
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path starPath = new Path();
    private volatile DribbleMode selectedMode = DribbleMode.TIMED;
    private volatile int bestScore;
    private volatile boolean newBest;
    private volatile String poseStatus = "off";
    private final float dp;
    private volatile int reservedRight;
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
        starPaint.setColor(Color.rgb(255, 214, 10));
        starEdgePaint.setStyle(Paint.Style.STROKE);
        starEdgePaint.setStrokeWidth(3 * dp);
        starEdgePaint.setColor(Color.rgb(255, 140, 0));
        handPaint.setStyle(Paint.Style.STROKE);
        handPaint.setStrokeWidth(4 * dp);
        handPaint.setColor(Color.rgb(80, 220, 255));
    }

    /** Called from the UI thread with the newest result. */
    public void setResult(DribblePipeline.FrameResult r) {
        result = r;
        invalidate();
    }

    public void setSelectedMode(DribbleMode m) { selectedMode = m; invalidate(); }
    public void setBestScore(int s) { bestScore = s; invalidate(); }
    public void setNewBest(boolean b) { newBest = b; invalidate(); }
    /** Width in pixels taken by controls at the right edge (landscape); used before and after a round, when they are shown. */
    public void setReservedRight(int px) { reservedRight = px; invalidate(); }
    public void setPoseStatus(String s) { poseStatus = s; invalidate(); }

    @Override
    protected void onDraw(Canvas canvas) {
        DribblePipeline.FrameResult r = result;
        float w = getWidth(), h = getHeight();
        if (r == null) return;
        boolean controlsShown = r.state == DribbleRound.State.READY || r.state == DribbleRound.State.DONE;
        float cx = (controlsShown ? w - reservedRight : w) / 2f;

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
            float left = getPaddingLeft(), top = getPaddingTop();
            canvas.drawCircle(left + 36 * dp, top + 40 * dp, 14 * dp, lightPaint);
            smallPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(r.live ? "LIVE" : "DEAD", left + 58 * dp, top + 48 * dp, smallPaint);
            smallPaint.setTextAlign(Paint.Align.CENTER);
        }

        boolean game = r.mode == DribbleMode.GAME;
        boolean free = r.mode == DribbleMode.FREE;
        switch (r.state) {
            case READY:
                drawFitted(canvas, selectedMode == DribbleMode.GAME ? "Catch the stars" : "Stand back, ball in view", cx, h * 0.35f, midPaint);
                String hint = selectedMode == DribbleMode.GAME
                        ? ("unavailable".equals(poseStatus) ? "Hand tracking unavailable"
                        : "ready".equals(poseStatus) ? "Keep dribbling, touch stars with either hand. Best " + bestScore
                        : "Loading hand tracking...")
                        : selectedMode == DribbleMode.FREE ? "Tap Start, tap End when you are done" : "Tap Start";
                drawFitted(canvas, hint, cx, h * 0.35f + 52 * dp, smallPaint);
                break;
            case COUNTDOWN:
                drawFitted(canvas, String.format(Locale.US, "%.0f", r.secondsLeft), cx, h * 0.5f, bigPaint);
                break;
            case RUNNING:
                if (game) {
                    drawGame(canvas, r, w, h, cx);
                } else if (free) {
                    drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "%.1f per second", r.rate), cx, h * 0.38f + 56 * dp, midPaint);
                    drawFitted(canvas, formatTime(r.elapsedSec), w - getPaddingRight() - 80 * dp, getPaddingTop() + 56 * dp, midPaint);
                } else {
                    drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "%.1f per second", r.rate), cx, h * 0.38f + 56 * dp, midPaint);
                    drawFitted(canvas, String.format(Locale.US, "%.0f s", r.secondsLeft), w - getPaddingRight() - 70 * dp, getPaddingTop() + 56 * dp, midPaint);
                }
                break;
            case DONE:
                if (game && r.game != null) {
                    drawFitted(canvas, String.valueOf(r.game.score), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "points - %d stars caught, %d missed", r.game.caught, r.game.missed), cx, h * 0.38f + 56 * dp, midPaint);
                    drawFitted(canvas, newBest ? "New best!" : "Best " + bestScore, cx, h * 0.38f + 104 * dp, midPaint);
                    drawFitted(canvas, String.format(Locale.US, "%d dribbles", r.count), cx, h * 0.38f + 148 * dp, smallPaint);
                } else if (free) {
                    drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "dribbles in %s - %.1f per second", formatTime(r.elapsedSec), r.averagePerSecond), cx, h * 0.38f + 56 * dp, midPaint);
                } else {
                    drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "dribbles - %.1f per second", r.averagePerSecond), cx, h * 0.38f + 56 * dp, midPaint);
                }
                break;
        }
    }

    private static String formatTime(double seconds) {
        int s = (int) Math.round(seconds);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    /** Game round: stars, hand circles, score, level, time and a hint when the dribble is dead. Game coordinates are already in display space. */
    private void drawGame(Canvas canvas, DribblePipeline.FrameResult r, float w, float h, float cx) {
        float scale = Math.max(w / r.frameWidth, h / r.frameHeight);
        float offX = (w - r.frameWidth * scale) / 2f, offY = (h - r.frameHeight * scale) / 2f;
        float unit = r.frameHeight * scale;                       // one picture height in pixels
        StarGame.Snapshot g = r.game;
        if (g != null) {
            for (int i = 0; i < g.starX.length; i++) {
                drawStar(canvas, offX + (float) g.starX[i] * unit, offY + (float) g.starY[i] * unit, (float) g.starRadius[i] * unit, r.live);
            }
            if (!Double.isNaN(g.lastCatchT) && r.timeSec - g.lastCatchT < 0.5) {            // "+10" rises where the star was caught
                float rise = (float) (r.timeSec - g.lastCatchT) * 80 * dp;
                drawFitted(canvas, "+10", offX + (float) g.lastCatchX * unit, offY + (float) g.lastCatchY * unit - rise, midPaint);
            }
            float scoreY = Math.max(h * 0.18f, getPaddingTop() + 100 * dp);      // the big digits are about 90 dp tall
            drawFitted(canvas, String.valueOf(g.score), cx, scoreY, bigPaint);
            drawFitted(canvas, String.format(Locale.US, "level %d - %d dribbles", g.level + 1, r.count), cx, scoreY + 36 * dp, smallPaint);
            if (!r.live || (!Double.isNaN(g.lastDeadCatchT) && r.timeSec - g.lastDeadCatchT < 0.8)) {
                drawFitted(canvas, "keep dribbling!", cx, h * 0.62f, midPaint);
            }
        }
        for (StarGame.Hand hand : r.hands) {
            canvas.drawCircle(offX + (float) hand.x * unit, offY + (float) hand.y * unit, (float) hand.radius * unit, handPaint);
        }
        drawFitted(canvas, String.format(Locale.US, "%.0f s", r.secondsLeft), w - getPaddingRight() - 70 * dp, getPaddingTop() + 56 * dp, midPaint);
    }

    /** A five-point star; grey while the dribble is dead (it would score nothing). */
    private void drawStar(Canvas canvas, float x, float y, float radius, boolean live) {
        starPath.reset();
        for (int i = 0; i < 10; i++) {
            double angle = -Math.PI / 2 + i * Math.PI / 5;
            float rr = (i % 2 == 0) ? radius : radius * 0.45f;
            float px = x + (float) Math.cos(angle) * rr, py = y + (float) Math.sin(angle) * rr;
            if (i == 0) starPath.moveTo(px, py);
            else starPath.lineTo(px, py);
        }
        starPath.close();
        starPaint.setColor(live ? Color.rgb(255, 214, 10) : Color.rgb(150, 150, 150));
        canvas.drawPath(starPath, starPaint);
        canvas.drawPath(starPath, starEdgePaint);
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
