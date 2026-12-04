package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.ml.PoseEstimator;
import com.benchwarmer.ml.PoseResult;
import com.benchwarmer.ml.VisionPipeline;
import com.benchwarmer.shots.ShotSession;
import com.benchwarmer.tracking.TrackPoint;

import java.util.List;
import java.util.Locale;

/**
 * A transparent View laid on top of the camera preview that draws, with Canvas:
 *  - the shot tracker: score (makes / attempts / %), a MAKE!/MISS flash, the locked rim and the
 *    ball's recent path ("trail"),
 *  - the raw detector boxes and the pose skeleton (for checking/benchmarking).
 *
 * Coordinate mapping: results are in camera-frame pixels (e.g. 480×640), but the view is the
 * size of the screen. The PreviewView uses "FILL_CENTER": it scales the frame up until it
 * fills the screen and crops whatever sticks out, centered. We do the same math here so the
 * boxes land on the right spot.
 */
public class OverlayView extends View {

    private static final float MIN_VISIBILITY = 0.5f;

    private final Paint boxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ballPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint personPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint();
    private final Paint bonePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint jointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trailPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ballDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint flashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    /** How long the MAKE!/MISS banner stays on screen after a shot, in seconds. */
    private static final double FLASH_SECONDS = 1.5;

    private VisionPipeline.FrameResult result; // only touched on the UI thread
    private boolean demo;                       // draw a made-up score card (for looking at the design)
    private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardBigPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cardSmallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // The constructor with AttributeSet is what Android calls when the view comes from XML.
    public OverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density; // 1 dp ≈ 1/160 inch

        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(2 * dp);
        boxPaint.setColor(Color.rgb(0, 200, 255));

        ballPaint.set(boxPaint);
        ballPaint.setStrokeWidth(3 * dp);
        ballPaint.setColor(Color.rgb(255, 140, 0)); // orange for the ball

        personPaint.set(boxPaint);
        personPaint.setColor(Color.rgb(80, 220, 120)); // green for people (v2 model)

        labelPaint.setColor(Color.WHITE);
        labelPaint.setTextSize(12 * dp);
        labelBgPaint.setColor(Color.argb(160, 0, 0, 0));

        bonePaint.setStrokeWidth(3 * dp);
        bonePaint.setColor(Color.argb(220, 120, 255, 120));
        jointPaint.setColor(Color.YELLOW);

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(4 * dp);
        rimPaint.setColor(Color.YELLOW);

        trailPaint.setStyle(Paint.Style.STROKE);
        trailPaint.setStrokeWidth(3 * dp);
        trailPaint.setStrokeCap(Paint.Cap.ROUND);
        trailPaint.setColor(Color.argb(200, 255, 140, 0));

        ballDotPaint.setColor(Color.rgb(255, 140, 0));
        ballDotPaint.setStrokeWidth(3 * dp);

        scorePaint.setColor(Color.WHITE);
        scorePaint.setTextSize(30 * dp);
        scorePaint.setFakeBoldText(true);
        scorePaint.setTextAlign(Paint.Align.RIGHT);
        scorePaint.setShadowLayer(4 * dp, 0, 0, Color.BLACK);   // readable on any background

        cardPaint.setColor(Color.argb(170, 0, 0, 0));
        cardBigPaint.setColor(Color.WHITE);
        cardBigPaint.setTextSize(36 * dp);
        cardBigPaint.setFakeBoldText(true);
        cardBigPaint.setTextAlign(Paint.Align.CENTER);
        cardSmallPaint.setColor(Color.argb(230, 255, 255, 255));
        cardSmallPaint.setTextSize(17 * dp);
        cardSmallPaint.setTextAlign(Paint.Align.CENTER);

        flashPaint.setTextSize(64 * dp);
        flashPaint.setFakeBoldText(true);
        flashPaint.setTextAlign(Paint.Align.CENTER);
        flashPaint.setShadowLayer(6 * dp, 0, 0, Color.BLACK);
    }

    /** Shows a made-up score card even before any shot, to look at the design. */
    public void setDemo(boolean demo) {
        this.demo = demo;
        invalidate();
    }

    /** Must be called on the UI thread. Triggers a redraw. */
    public void setResult(VisionPipeline.FrameResult result) {
        this.result = result;
        invalidate(); // asks Android to call onDraw() soon
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        VisionPipeline.FrameResult r = result;
        if (r == null) return;

        // FILL_CENTER: same scale for x and y, large enough to cover the whole view.
        float scale = Math.max(getWidth() / (float) r.frameWidth, getHeight() / (float) r.frameHeight);
        float offsetX = (getWidth() - r.frameWidth * scale) / 2f;
        float offsetY = (getHeight() - r.frameHeight * scale) / 2f;

        for (Detection d : r.detections) {
            float l = offsetX + d.left * scale, t = offsetY + d.top * scale;
            float rt = offsetX + d.right * scale, b = offsetY + d.bottom * scale;
            boolean isBall = "sports ball".equals(d.label) || "ball".equals(d.label);
            boolean isPerson = "person".equals(d.label);
            canvas.drawRect(l, t, rt, b, isBall ? ballPaint : isPerson ? personPaint : boxPaint);

            String text = String.format(java.util.Locale.US, "%s %.0f%%", d.label, d.score * 100);
            float tw = labelPaint.measureText(text);
            float th = labelPaint.getTextSize();
            canvas.drawRect(l, t - th - 6, l + tw + 8, t, labelBgPaint);
            canvas.drawText(text, l + 4, t - 5, labelPaint);
        }

        PoseResult p = r.pose;
        if (p != null) {
            float w = r.frameWidth * scale, h = r.frameHeight * scale;
            for (int[] c : PoseEstimator.CONNECTIONS) {
                if (p.visibility[c[0]] < MIN_VISIBILITY || p.visibility[c[1]] < MIN_VISIBILITY) continue;
                canvas.drawLine(offsetX + p.x[c[0]] * w, offsetY + p.y[c[0]] * h,
                        offsetX + p.x[c[1]] * w, offsetY + p.y[c[1]] * h, bonePaint);
            }
            float radius = 4 * getResources().getDisplayMetrics().density;
            for (int i = 0; i < PoseResult.NUM_LANDMARKS; i++) {
                if (p.visibility[i] < MIN_VISIBILITY) continue;
                canvas.drawCircle(offsetX + p.x[i] * w, offsetY + p.y[i] * h, radius, jointPaint);
            }
        }

        if (r.shots != null) {
            drawShots(canvas, r.shots, scale, offsetX, offsetY);
        }
    }

    /**
     * The score card in the top-right corner: makes / attempts big, the percentage, "n in a row" from 3 makes,
     * and one dot per recent shot (green = make, red = miss, newest on the right).
     */
    private void drawScoreCard(Canvas canvas, ShotSession.Snapshot s) {
        String main = s.makes + " / " + s.attempts;
        String sub = s.attempts == 0 ? "no shots yet" : String.format(Locale.US, "%.0f%%", s.percent);
        if (s.streak >= 3) sub += String.format(Locale.US, "  ·  %d in a row", s.streak);
        int n = s.recent.length;
        float step = 14 * dp, radius = 5 * dp;
        float dotsWidth = n == 0 ? 0 : (n - 1) * step + 2 * radius * 1.3f;

        // The card is as wide as its widest line (plus a margin), so big numbers never get cut off.
        float pad = 18 * dp;
        float width = Math.max(150 * dp, Math.max(cardBigPaint.measureText(main),
                Math.max(cardSmallPaint.measureText(sub), dotsWidth)) + 2 * pad);
        float height = 118 * dp, margin = 12 * dp;
        float right = getWidth() - margin, left = right - width, top = margin, bottom = top + height;
        canvas.drawRoundRect(left, top, right, bottom, 16 * dp, 16 * dp, cardPaint);
        float cx = (left + right) / 2f;

        canvas.drawText(main, cx, top + 44 * dp, cardBigPaint);
        cardSmallPaint.setColor(s.streak >= 3 ? Color.rgb(255, 214, 80) : Color.argb(230, 255, 255, 255));
        canvas.drawText(sub, cx, top + 72 * dp, cardSmallPaint);

        // One dot per recent shot, centred (green = make, red = miss, newest on the right and a bit bigger).
        float x = cx - (n - 1) * step / 2f, y = top + 95 * dp;
        for (int i = 0; i < n; i++, x += step) {
            dotPaint.setColor(s.recent[i] ? Color.rgb(60, 220, 90) : Color.rgb(240, 70, 60));
            canvas.drawCircle(x, y, i == n - 1 ? radius * 1.3f : radius, dotPaint);
        }
    }

    private void drawShots(Canvas canvas, ShotSession.Snapshot s, float scale, float offsetX, float offsetY) {
        // Locked rim: thick yellow box. (Not yet locked: nothing - the raw detection box shows it.)
        if (s.rim != null && s.rimLocked) {
            canvas.drawRect(offsetX + s.rim.left * scale, offsetY + s.rim.top * scale,
                    offsetX + s.rim.right * scale, offsetY + s.rim.bottom * scale, rimPaint);
        }

        // Ball trail: a line through the last positions, plus a dot on the current one
        // (filled = the detector saw it, hollow = the tracker is only predicting).
        List<TrackPoint> trail = s.trail;
        for (int i = 1; i < trail.size(); i++) {
            TrackPoint a = trail.get(i - 1), b = trail.get(i);
            canvas.drawLine(offsetX + (float) a.x * scale, offsetY + (float) a.y * scale,
                    offsetX + (float) b.x * scale, offsetY + (float) b.y * scale, trailPaint);
        }
        if (s.ball != null) {
            ballDotPaint.setStyle(s.ball.measured ? Paint.Style.FILL : Paint.Style.STROKE);
            canvas.drawCircle(offsetX + (float) s.ball.x * scale, offsetY + (float) s.ball.y * scale,
                    6 * dp, ballDotPaint);
        }

        drawScoreCard(canvas, demo ? ShotSession.demo() : s);

        // Camera moving too much: say so, counting is paused (ShotSession drops the shot in progress).
        if (s.paused) {
            flashPaint.setColor(Color.rgb(255, 200, 0));
            flashPaint.setAlpha(255);
            float size = flashPaint.getTextSize();
            flashPaint.setTextSize(32 * dp);
            canvas.drawText("Hold the phone still - counting paused", getWidth() / 2f, getHeight() * 0.25f, flashPaint);
            flashPaint.setTextSize(size);
        }

        // MAKE!/MISS banner in the middle, fading out.
        if (s.lastShot != null && s.secondsSinceLastShot < FLASH_SECONDS) {
            int alpha = (int) (255 * (1 - s.secondsSinceLastShot / FLASH_SECONDS));
            flashPaint.setColor(s.lastShot.made ? Color.rgb(60, 220, 90) : Color.rgb(240, 70, 60));
            flashPaint.setAlpha(Math.max(0, Math.min(255, alpha)));
            canvas.drawText(s.lastShot.made ? "MAKE!" : "MISS", getWidth() / 2f, getHeight() * 0.42f, flashPaint);
        }
    }
}
