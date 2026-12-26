package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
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

    private static final int AMBER = 0xFFFFBC3D, INK = 0xFF1C1B18, PAPER = 0xFFF4F0E6, GLASS = 0xCC121210;

    private final Paint bigPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint midPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path starPath = new Path();
    private final RectF box = new RectF();
    private volatile DribbleMode selectedMode = DribbleMode.TIMED;
    private volatile int bestScore, roundSeconds = 30, reservedRight;
    private volatile boolean newBest;
    private int shownCount;                         // to notice a new dribble and "pop" the number
    private long popStartMs, partyStartMs;
    private final float dp;
    private volatile DribblePipeline.FrameResult result;

    public DribbleOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = context.getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{bigPaint, midPaint, smallPaint}) {
            p.setColor(PAPER);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            p.setShadowLayer(6 * dp, 0, 2 * dp, Color.argb(160, 0, 0, 0));
        }
        bigPaint.setTextSize(130 * dp);
        midPaint.setTextSize(34 * dp);
        smallPaint.setTextSize(17 * dp);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setStrokeWidth(4 * dp);
        markerPaint.setColor(AMBER);
        starPaint.setColor(AMBER);
        starEdgePaint.setStyle(Paint.Style.STROKE);
        starEdgePaint.setStrokeWidth(3 * dp);
        starEdgePaint.setColor(0xFFEFA51E);
        handPaint.setStyle(Paint.Style.STROKE);
        handPaint.setStrokeWidth(4 * dp);
        handPaint.setColor(PAPER);
    }

    /** Called from the UI thread with the newest result. */
    public void setResult(DribblePipeline.FrameResult r) {
        if (r.count > shownCount) popStartMs = SystemClock.uptimeMillis();
        shownCount = r.count;
        result = r;
        invalidate();
    }

    public void setSelectedMode(DribbleMode m) { selectedMode = m; invalidate(); }
    public void setBestScore(int s) { bestScore = s; invalidate(); }
    public void setRoundSeconds(int s) { roundSeconds = s; }

    /** A new best throws confetti. */
    public void setNewBest(boolean b) {
        if (b && !newBest) partyStartMs = SystemClock.uptimeMillis();
        newBest = b;
        invalidate();
    }

    /** Width in pixels taken by controls at the right edge (landscape); used before and after a round, when they are shown. */
    public void setReservedRight(int px) { reservedRight = px; invalidate(); }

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

        float cornerX = w - getPaddingRight() - 56 * dp, cornerY = getPaddingTop() + 56 * dp;
        switch (r.state) {
            case READY:
                break;                                              // the card with the controls says it all
            case COUNTDOWN:
                float left = (float) r.secondsLeft, fraction = left - (float) Math.floor(left);
                ring(canvas, cx, h * 0.45f, 90 * dp, 10 * dp, fraction);
                centred(canvas, String.valueOf((int) Math.ceil(left)), cx, h * 0.45f, bigPaint, 1f + 0.15f * fraction);
                break;
            case RUNNING:
                drawLive(canvas, r.live);
                if (r.mode == DribbleMode.GAME) {
                    drawGame(canvas, r, w, h, cx);
                } else {
                    float pop = Math.max(0f, 1f - (SystemClock.uptimeMillis() - popStartMs) / 200f);
                    centred(canvas, String.valueOf(r.count), cx, h * 0.42f, bigPaint, 1f + 0.22f * pop);
                    pill(canvas, String.format(Locale.US, "%.1f per second", r.rate), cx, h * 0.42f + 96 * dp, GLASS, PAPER);
                    if (pop > 0) postInvalidateOnAnimation();       // keep drawing until the pop has settled
                }
                if (r.mode == DribbleMode.FREE) {
                    pill(canvas, formatTime(r.elapsedSec), cornerX, cornerY, GLASS, PAPER);
                } else {
                    float total = r.mode == DribbleMode.TIMED ? roundSeconds : 60f;
                    fillPaint.setColor(GLASS);
                    canvas.drawCircle(cornerX, cornerY, 40 * dp, fillPaint);
                    ring(canvas, cornerX, cornerY, 34 * dp, 6 * dp, (float) r.secondsLeft / total);
                    centred(canvas, String.format(Locale.US, "%.0f", r.secondsLeft), cornerX, cornerY, midPaint, 0.8f);
                }
                break;
            case DONE:
                drawResult(canvas, r, cx, h);
                break;
        }
    }

    /** The big number in a full ring, what it was, and the best (with confetti when it is a new one). */
    private void drawResult(Canvas canvas, DribblePipeline.FrameResult r, float cx, float h) {
        boolean game = r.mode == DribbleMode.GAME && r.game != null;
        float cy = h * 0.34f, radius = 84 * dp;
        fillPaint.setColor(GLASS);
        canvas.drawCircle(cx, cy, radius + 8 * dp, fillPaint);
        ring(canvas, cx, cy, radius, 10 * dp, 1f);
        centred(canvas, String.valueOf(game ? r.game.score : r.count), cx, cy, bigPaint, 0.62f);
        String what = game ? String.format(Locale.US, "points \u00B7 %d caught, %d missed", r.game.caught, r.game.missed)
                : r.mode == DribbleMode.FREE ? String.format(Locale.US, "dribbles in %s \u00B7 %.1f per second", formatTime(r.elapsedSec), r.averagePerSecond)
                : String.format(Locale.US, "dribbles \u00B7 %.1f per second", r.averagePerSecond);
        pill(canvas, what, cx, cy + radius + 34 * dp, GLASS, PAPER);
        if (r.mode != DribbleMode.FREE) {
            pill(canvas, newBest ? "NEW BEST!" : "Best " + bestScore, cx, cy + radius + 74 * dp, newBest ? AMBER : GLASS, newBest ? INK : PAPER);
        }
        if (newBest) drawConfetti(canvas);
    }

    /** 70 small pieces falling for 2.5 s. Their places come from the piece's index, so nothing is stored or allocated. */
    private void drawConfetti(Canvas canvas) {
        float t = (SystemClock.uptimeMillis() - partyStartMs) / 2500f;
        if (t >= 1f) return;
        for (int i = 0; i < 70; i++) {
            float x = (i * 0.6180339f % 1f) * getWidth() + (float) Math.sin(t * 9 + i) * 14 * dp;
            float y = -30 * dp + t * (getHeight() + 60 * dp) * (0.75f + (i % 7) * 0.08f);
            fillPaint.setColor(i % 3 == 0 ? PAPER : AMBER);
            canvas.save();
            canvas.rotate(t * 500 + i * 37, x, y);
            canvas.drawRect(x - 4 * dp, y - 2.5f * dp, x + 4 * dp, y + 2.5f * dp, fillPaint);
            canvas.restore();
        }
        postInvalidateOnAnimation();
    }

    /** Top left, while a round runs: green "LIVE", or a red reminder when the dribble has stopped. */
    private void drawLive(Canvas canvas, boolean live) {
        String text = live ? "LIVE" : "KEEP DRIBBLING";
        float x = getPaddingLeft() + 16 * dp, y = getPaddingTop() + 40 * dp;
        float width = smallPaint.measureText(text) + 46 * dp;
        box.set(x, y - 18 * dp, x + width, y + 18 * dp);
        fillPaint.setColor(GLASS);
        canvas.drawRoundRect(box, 18 * dp, 18 * dp, fillPaint);
        fillPaint.setColor(live ? 0xFF4FCB7A : 0xFFFF6F66);
        canvas.drawCircle(x + 18 * dp, y, 6 * dp, fillPaint);
        smallPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(text, x + 32 * dp, y + 6 * dp, smallPaint);
        smallPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** A grey circle with an amber arc for {@code fraction} of it, starting at the top. */
    private void ring(Canvas canvas, float x, float y, float radius, float thickness, float fraction) {
        box.set(x - radius, y - radius, x + radius, y + radius);
        ringPaint.setStrokeWidth(thickness);
        ringPaint.setColor(0x40F4F0E6);
        canvas.drawOval(box, ringPaint);
        ringPaint.setColor(AMBER);
        canvas.drawArc(box, -90, 360 * Math.max(0f, Math.min(1f, fraction)), false, ringPaint);
    }

    /** Text centred on (x, y) both ways, optionally scaled around that point. */
    private void centred(Canvas canvas, String text, float x, float y, Paint paint, float scale) {
        canvas.save();
        canvas.scale(scale, scale, x, y);
        canvas.drawText(text, x, y - (paint.ascent() + paint.descent()) / 2f, paint);
        canvas.restore();
    }

    /** Short text on a rounded background, centred on (x, y). */
    private void pill(Canvas canvas, String text, float x, float y, int background, int color) {
        float half = smallPaint.measureText(text) / 2f + 14 * dp;
        box.set(x - half, y - 16 * dp, x + half, y + 16 * dp);
        fillPaint.setColor(background);
        canvas.drawRoundRect(box, 16 * dp, 16 * dp, fillPaint);
        smallPaint.setColor(color);
        centred(canvas, text, x, y, smallPaint, 1f);
        smallPaint.setColor(PAPER);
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
        starPaint.setColor(live ? AMBER : Color.rgb(150, 150, 150));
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
