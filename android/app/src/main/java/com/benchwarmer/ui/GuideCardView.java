package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;

import com.benchwarmer.R;

/** The drawing under each guide step: where the phone goes, what to check, what you get, what you hear. */
public class GuideCardView extends GuideArt {

    private GuidePhotoView photo;

    public GuideCardView(Context context, AttributeSet attrs) {
        super(context, attrs, 140);
    }

    /** The last step's words follow the shot playing in the picture. */
    public void follow(GuidePhotoView photo) {
        this.photo = photo;
        photo.whenLoaded(this::invalidate);      // without animation nothing else would redraw the words
    }

    @Override
    void draw(Canvas canvas, float t) {
        if (step == 0) plan(canvas, t);
        else if (step == 1) checks(canvas, t);
        else if (step == 2) preview(canvas, t);
        else heard(canvas, t);
    }

    private float cx, cy, scale;                 // the little court: metres from the basket, basket at the bottom

    private float px(double x) {
        return cx + (float) x * scale;
    }

    private float py(double y) {
        return cy - (float) y * scale;
    }

    private void courtLine(Canvas canvas, double[][] points) {
        path.reset();
        for (int i = 0; i < points.length; i++) {
            if (i == 0) path.moveTo(px(points[i][0]), py(points[i][1]));
            else path.lineTo(px(points[i][0]), py(points[i][1]));
        }
        canvas.drawPath(path, paint);
    }

    private void arc(Canvas canvas, double radius) {
        double[][] p = new double[31][];
        for (int i = 0; i < p.length; i++) p[i] = new double[]{radius * Math.cos(Math.PI * i / 30), radius * Math.sin(Math.PI * i / 30)};
        courtLine(canvas, p);
    }

    /** Seen from above: the phone moves out to the side and its view opens to take in you and the hoop. */
    private void plan(Canvas canvas, float t) {
        cx = 150;
        cy = 120;
        scale = 14;
        stroke(color(R.color.bar_idle), 1.2f);
        courtLine(canvas, new double[][]{{-7.5, 7.4}, {-7.5, -1.2}, {7.5, -1.2}, {7.5, 7.4}});
        courtLine(canvas, new double[][]{{-3, -1.2}, {-1.8, 4.6}, {1.8, 4.6}, {3, -1.2}});
        arc(canvas, 6.25);
        stroke(color(R.color.action), 2);
        canvas.drawCircle(px(0), py(0), 4, paint);

        float k = ease((t - 0.3f) / 0.9f), phoneX = px(2 + 6.6 * k), phoneY = py(7 - 4.6 * k), meX = px(1.2), meY = py(5.4);
        double toHoop = Math.atan2(py(0) - phoneY, px(0) - phoneX), toMe = Math.atan2(meY - phoneY, meX - phoneX);
        if (toHoop < 0) toHoop += 2 * Math.PI;
        if (toMe < 0) toMe += 2 * Math.PI;
        double middle = (toHoop + toMe) / 2, half = (Math.abs(toHoop - toMe) / 2 + 0.16) * ease((t - 1.1f) / 0.5f);
        if (half > 0) {
            fill(0xff000000);
            int amber = color(R.color.action) & 0x00ffffff;
            paint.setShader(new RadialGradient(phoneX, phoneY, 150, amber | 0x57000000, amber | 0x0a000000, Shader.TileMode.CLAMP));
            canvas.drawArc(new RectF(phoneX - 150, phoneY - 150, phoneX + 150, phoneY + 150),
                    (float) Math.toDegrees(middle - half), (float) Math.toDegrees(2 * half), true, paint);
            paint.setShader(null);
        }
        fill(color(R.color.text_primary));
        canvas.drawCircle(meX, meY, 6, paint);
        text(canvas, "You", meX - 12, meY + 4, 11, color(R.color.text_muted), false, Paint.Align.RIGHT);
        box(canvas, phoneX - 6, phoneY - 10, 12, 20, 3, color(R.color.action));
        text(canvas, "Phone", phoneX, phoneY + 25, 11, color(R.color.action), true, Paint.Align.CENTER);
    }

    private void checks(Canvas canvas, float t) {
        box(canvas, 24, 4, 312, 112, 18, color(R.color.surface));
        String[] lines = {"Your whole body, feet included", "The whole hoop, with room above it"};
        for (int i = 0; i < lines.length; i++) {
            float y = 38 + i * 46, a = ease((t - (0.6f + 0.7f * i)) / 0.35f);
            fill(color(a > 0 ? R.color.make : R.color.surface_high));
            canvas.drawCircle(52, y, 11, paint);
            if (a > 0) {
                stroke(color(R.color.bg), 2.2f);
                path.reset();
                path.moveTo(47, y);
                path.lineTo(51, y + 4);
                path.lineTo(51 + 7 * a, y + 4 - 8 * a);
                canvas.drawPath(path, paint);
            }
            text(canvas, lines[i], 74, y + 5, 13.5f, color(a > 0 ? R.color.text_primary : R.color.text_muted), false, Paint.Align.LEFT);
        }
    }

    /** What the four taps buy you. The marks are an example, not your shots. */
    private void preview(Canvas canvas, float t) {
        box(canvas, 24, 4, 312, 124, 18, color(R.color.surface));
        text(canvas, "Your shot map", 44, 34, 13.5f, color(R.color.text_primary), true, Paint.Align.LEFT);
        text(canvas, "Green is a make,", 44, 60, 11.5f, color(R.color.text_muted), false, Paint.Align.LEFT);
        text(canvas, "red is a miss.", 44, 77, 11.5f, color(R.color.text_muted), false, Paint.Align.LEFT);
        cx = 262;
        cy = 114;
        scale = 11.5f;
        stroke(color(R.color.bar_idle), 1);
        courtLine(canvas, new double[][]{{-2.6, -0.6}, {-1.7, 4.4}, {1.7, 4.4}, {2.6, -0.6}});
        arc(canvas, 5.4);
        stroke(color(R.color.action), 1.5f);
        canvas.drawCircle(px(0), py(0), 3, paint);
        double[][] shots = {{4.1, 3.1, 1}, {3.5, 3.9, 1}, {4.6, 2.4, 0}, {2.2, 4.9, 1}, {-0.4, 5.6, 1}, {0.9, 5.2, 0},
                {-3.9, 3.2, 1}, {1.3, 2.6, 1}, {-2.9, 4.4, 0}, {4.9, 1.4, 1}};
        for (int i = 0; i < shots.length; i++) {
            if (t < 1.9f + i * 0.13f) continue;
            float x = px(shots[i][0]), y = py(shots[i][1]);
            if (shots[i][2] > 0) {
                fill(color(R.color.make));
                canvas.drawCircle(x, y, 3.6f, paint);
            } else {
                stroke(color(R.color.miss), 1.8f);
                canvas.drawLine(x - 3, y - 3, x + 3, y + 3, paint);
                canvas.drawLine(x - 3, y + 3, x + 3, y - 3, paint);
            }
        }
    }

    private void heard(Canvas canvas, float t) {
        box(canvas, 24, 12, 312, 86, 18, color(R.color.surface));
        text(canvas, "Heard on court", 44, 42, 11, color(R.color.text_muted), true, Paint.Align.LEFT);
        boolean made = photo != null && GuidePhotoView.madeAt(t, photo.frameCount());
        text(canvas, made ? "\"Make, 1 of 1\"" : "…", 44, 75, 20,
                color(made ? R.color.text_primary : R.color.text_muted), true, Paint.Align.LEFT);
    }
}
