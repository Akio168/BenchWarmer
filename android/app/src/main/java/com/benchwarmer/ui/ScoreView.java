package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.shots.ShotSession;

import java.util.Locale;

/**
 * The score in the side panel of the shot screen: makes / attempts big, the percentage, "n in a row" from 3 makes,
 * and one dot per recent shot (green = make, red = miss, newest on the right and a bit bigger).
 */
public class ScoreView extends View {

    private final Paint card = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private ShotSession.Snapshot shots;

    public ScoreView(Context context, AttributeSet attrs) {
        super(context, attrs);
        big.setTypeface(Fonts.score(context));
        small.setTypeface(Fonts.body(context));
        dp = getResources().getDisplayMetrics().density;
        card.setColor(Color.argb(190, 18, 18, 16));        // see-through: the picture runs behind it
        big.setColor(Color.WHITE);
        big.setFakeBoldText(true);
        big.setTextAlign(Paint.Align.CENTER);
        small.setTextSize(18 * dp);
        small.setTextAlign(Paint.Align.CENTER);
    }

    /** UI thread only. */
    public void show(ShotSession.Snapshot shots) {
        this.shots = shots;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        ShotSession.Snapshot s = shots;
        if (s == null) return;
        float w = getWidth(), h = getHeight(), cx = w / 2f;
        canvas.drawRoundRect(0, 0, w, h, 18 * dp, 18 * dp, card);

        String main = s.makes + " / " + s.attempts;
        big.setTextSize(Math.min(64 * dp, h * 0.45f));
        float room = w - 24 * dp;
        if (big.measureText(main) > room) big.setTextSize(big.getTextSize() * room / big.measureText(main));
        canvas.drawText(main, cx, h * 0.48f, big);

        String sub = s.attempts == 0 ? "no shots yet" : String.format(Locale.US, "%.0f%%", s.percent);
        if (s.streak >= 3) sub += String.format(Locale.US, "  ·  %d in a row", s.streak);
        small.setColor(s.streak >= 3 ? Color.rgb(255, 214, 80) : Color.rgb(214, 209, 196));
        canvas.drawText(sub, cx, h * 0.68f, small);

        int n = s.recent.length;
        float step = Math.min(20 * dp, (w - 32 * dp) / Math.max(1, n)), radius = Math.min(6 * dp, step * 0.36f);
        float x = cx - (n - 1) * step / 2f, y = h * 0.85f;
        for (int i = 0; i < n; i++, x += step) {
            dot.setColor(s.recent[i] ? Color.rgb(60, 220, 90) : Color.rgb(240, 70, 60));
            canvas.drawCircle(x, y, i == n - 1 ? radius * 1.3f : radius, dot);
        }
    }
}
