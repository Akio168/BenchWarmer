package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;

import com.benchwarmer.R;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The photograph of each guide step with what the app would see drawn over it: you, the hoop, the court corners, and on
 * the last step a real made shot playing with the path of the ball.
 *
 * The pictures are of the developer and are not in the public repository (assets/guide/, 640x480). The positions below
 * belong to those pictures.
 */
public class GuidePhotoView extends GuideArt {

    private static final String FOLDER = "guide", STILL = "still.jpg";
    private static final float K = 360f / 640;                       // picture pixels to design units
    private static final float CLIP_FPS = 11, LOOP_SECONDS = 4.6f;
    private static final int MADE_AT_FRAME = 1105;                   // the ball is through the net from here
    private static final float[][] COURT = {{196, 315}, {458, 363}, {565, 311}, {345, 293}};
    /** Where the detector saw the ball in the shot: {frame, x, y}. */
    private static final int[][] BALL = {
            {1087, 195, 125}, {1088, 221, 70}, {1089, 247, 28}, {1090, 261, 13}, {1091, 270, 10}, {1092, 281, 10},
            {1093, 288, 14}, {1094, 302, 36}, {1095, 309, 53}, {1096, 312, 67}, {1097, 316, 81}, {1098, 322, 106},
            {1100, 322, 164}, {1101, 322, 165}, {1102, 324, 168}, {1103, 327, 169}, {1105, 333, 192}, {1106, 334, 208},
            {1107, 334, 219}, {1108, 333, 251}, {1109, 331, 290}};

    private final List<Bitmap> clip = new ArrayList<>();
    private final List<Integer> frames = new ArrayList<>();
    private Bitmap still;
    private Runnable whenLoaded;
    private final RectF picture = new RectF(0, 0, 360, 270);

    public GuidePhotoView(Context context, AttributeSet attrs) {
        super(context, attrs, 270);
        new Thread(this::load, "guide-pictures").start();           // decoding takes too long for the screen's thread
    }

    /** False in a build made without the pictures: the guide is then not offered. */
    public static boolean available(Context context) {
        try (InputStream in = context.getAssets().open(FOLDER + "/" + STILL)) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void load() {
        try {
            String[] names = getContext().getAssets().list(FOLDER);
            if (names == null) return;
            List<Integer> numbers = new ArrayList<>();
            for (String n : names) if (n.startsWith("f")) numbers.add(Integer.parseInt(n.substring(1, n.indexOf('.'))));
            Collections.sort(numbers);
            List<Bitmap> loaded = new ArrayList<>();
            for (int n : numbers) loaded.add(decode("f" + n + ".jpg"));
            Bitmap first = decode(STILL);
            post(() -> {
                still = first;
                frames.addAll(numbers);
                clip.addAll(loaded);
                invalidate();
                if (whenLoaded != null) whenLoaded.run();
            });
        } catch (IOException ignored) {                              // the guide's words still work without pictures
        }
    }

    private Bitmap decode(String name) throws IOException {
        try (InputStream in = getContext().getAssets().open(FOLDER + "/" + name)) {
            return BitmapFactory.decodeStream(in);
        }
    }

    @Override
    void draw(Canvas canvas, float t) {
        if (still == null || clip.isEmpty()) return;
        if (step < 3) canvas.drawBitmap(still, null, picture, paint(true));
        if (step == 0) {
            fadeEdges(canvas);
            chip(canvas, "What the phone sees", 180, 252, color(R.color.action), 1);
        } else if (step == 1) {
            shade(canvas, 0.22f * ease(t / 0.4f));
            fadeEdges(canvas);
            you(canvas, t);
            hoop(canvas, t);
        } else if (step == 2) {
            shade(canvas, 0.3f * ease(t / 0.4f));
            fadeEdges(canvas);
            court(canvas, t);
        } else {
            shot(canvas, t);
        }
    }

    private Paint paint(boolean forPicture) {
        fill(0xff000000);
        paint.setFilterBitmap(forPicture);
        return paint;
    }

    private void shade(Canvas canvas, float amount) {
        fill((Math.round(amount * 255) << 24) | 0x0c0c0a);
        canvas.drawRect(picture, paint);
    }

    /** The picture runs into the page at the top and bottom instead of ending on a hard edge. */
    private void fadeEdges(Canvas canvas) {
        int page = color(R.color.bg), clear = page & 0x00ffffff;
        fill(0xff000000);
        paint.setShader(new LinearGradient(0, 0, 0, 40, page, clear, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, 360, 40, paint);
        paint.setShader(new LinearGradient(0, 230, 0, 270, clear, page, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 230, 360, 270, paint);
        paint.setShader(null);
    }

    private void chip(Canvas canvas, String s, float x, float y, int dot, float alpha) {
        paint.setTextSize(11);
        float w = paint.measureText(s) * 1.06f + 28;
        box(canvas, x - w / 2, y - 12, w, 23, 11.5f, fade(0xdb121210, alpha));
        fill(fade(dot, alpha));
        canvas.drawCircle(x - w / 2 + 11, y - 0.5f, 3, paint);
        text(canvas, s, x - w / 2 + 19, y + 3.5f, 11, fade(color(R.color.text_primary), alpha), true, Paint.Align.LEFT);
    }

    private static int fade(int color, float alpha) {
        return (Math.round((color >>> 24) * alpha) << 24) | (color & 0x00ffffff);
    }

    /** A frame around you that closes in. */
    private void you(Canvas canvas, float t) {
        float a = ease((t - 0.2f) / 0.6f);
        if (a <= 0) return;
        float grow = 14 * (1 - a), x0 = 103 * K - grow, y0 = 222 * K - grow, x1 = 183 * K + grow, y1 = 362 * K + grow;
        stroke(fade(color(R.color.text_primary), a), 2.5f);
        corner(canvas, x0, y0, 11, 11);
        corner(canvas, x1, y0, -11, 11);
        corner(canvas, x0, y1, 11, -11);
        corner(canvas, x1, y1, -11, -11);
        chip(canvas, "You", 143 * K, 375 * K + 4, color(R.color.make), a);
    }

    private void corner(Canvas canvas, float x, float y, float dx, float dy) {
        path.reset();
        path.moveTo(x + dx, y);
        path.lineTo(x, y);
        path.lineTo(x, y + dy);
        canvas.drawPath(path, paint);
    }

    private void hoop(Canvas canvas, float t) {
        float a = ease((t - 0.9f) / 0.6f);
        if (a <= 0) return;
        stroke(fade(color(R.color.action), a), 2.5f);
        canvas.drawCircle(323 * K, 170 * K, 26 - 10 * a, paint);
        chip(canvas, "Hoop locked", 323 * K, 170 * K - 30, color(R.color.action), a);
    }

    /** The four corners drop onto the painted area one after the other. */
    private void court(Canvas canvas, float t) {
        int shown = 0;
        while (shown < 4 && t > 0.4f + shown * 0.45f) shown++;
        if (shown == 0) return;
        path.reset();
        for (int i = 0; i < shown; i++) {
            if (i == 0) path.moveTo(COURT[i][0] * K, COURT[i][1] * K);
            else path.lineTo(COURT[i][0] * K, COURT[i][1] * K);
        }
        if (shown == 4) {
            path.close();
            fill(fade(color(R.color.action), 0.2f));
            canvas.drawPath(path, paint);
        }
        stroke(color(R.color.action), 2);
        canvas.drawPath(path, paint);
        for (int i = 0; i < shown; i++) {
            float age = clamp((t - 0.4f - i * 0.45f) / 0.4f), x = COURT[i][0] * K, y = COURT[i][1] * K;
            fill(color(R.color.action));
            canvas.drawCircle(x, y, 5, paint);
            stroke(fade(color(R.color.action), 1 - age), 1.5f);
            canvas.drawCircle(x, y, 5 + 16 * age, paint);
        }
    }

    /** The made shot, its path, and the score as the shooting screen would show it. */
    private void shot(Canvas canvas, float t) {
        int frame = frameAt(t);
        canvas.drawBitmap(clip.get(frames.indexOf(frame)), null, picture, paint(true));
        fadeEdges(canvas);
        int seen = 0;
        while (seen < BALL.length && BALL[seen][0] <= frame) seen++;
        for (int i = 1; i < seen; i++) {                             // the newer the piece of path, the stronger
            float near = i / (float) seen;
            stroke(fade(color(R.color.action), 0.25f + 0.75f * near), 1.5f + 2.5f * near);
            canvas.drawLine(BALL[i - 1][1] * K, BALL[i - 1][2] * K, BALL[i][1] * K, BALL[i][2] * K, paint);
        }
        boolean made = frame >= MADE_AT_FRAME;
        box(canvas, 262, 14, 86, 46, 13, 0xdb121210);
        text(canvas, made ? "1 / 1" : "0 / 0", 305, 39, 20, color(R.color.text_primary), true, Paint.Align.CENTER);
        text(canvas, made ? "MAKE" : "shots", 305, 53, 10, color(made ? R.color.make : R.color.text_muted), true, Paint.Align.CENTER);
    }

    private int frameAt(float t) {
        return frames.get(Math.min(frames.size() - 1, (int) (t % LOOP_SECONDS * CLIP_FPS)));
    }

    /** True when the shot playing at this moment has gone in (for the words under the picture). */
    static boolean madeAt(float t, int frameCount) {
        return (int) (t % LOOP_SECONDS * CLIP_FPS) >= frameCount - 2 && frameCount > 0;
    }

    void whenLoaded(Runnable then) {
        whenLoaded = then;
    }

    int frameCount() {
        return frames.size();
    }
}
