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

/**
 * A transparent View laid on top of the camera preview that draws detector boxes and the
 * pose skeleton with Canvas.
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
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint();
    private final Paint bonePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint jointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private VisionPipeline.FrameResult result; // only touched on the UI thread

    // The constructor with AttributeSet is what Android calls when the view comes from XML.
    public OverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float dp = getResources().getDisplayMetrics().density; // 1 dp ≈ 1/160 inch

        boxPaint.setStyle(Paint.Style.STROKE);
        boxPaint.setStrokeWidth(2 * dp);
        boxPaint.setColor(Color.rgb(0, 200, 255));

        ballPaint.set(boxPaint);
        ballPaint.setStrokeWidth(3 * dp);
        ballPaint.setColor(Color.rgb(255, 140, 0)); // orange for the ball

        labelPaint.setColor(Color.WHITE);
        labelPaint.setTextSize(12 * dp);
        labelBgPaint.setColor(Color.argb(160, 0, 0, 0));

        bonePaint.setStrokeWidth(3 * dp);
        bonePaint.setColor(Color.argb(220, 120, 255, 120));
        jointPaint.setColor(Color.YELLOW);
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
            canvas.drawRect(l, t, rt, b, isBall ? ballPaint : boxPaint);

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
    }
}
