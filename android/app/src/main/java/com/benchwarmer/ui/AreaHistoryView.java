package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.R;

/** One area over the last sessions: a bar for the percentage made, "makes/shots" above, the day below. */
public class AreaHistoryView extends View {

    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private int[] makes = new int[0], shots = new int[0];
    private String[] days = new String[0];
    private int current = -1;

    public AreaHistoryView(Context context, AttributeSet attrs) {
        super(context, attrs);
        text.setTypeface(Fonts.body(context));
        dp = getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(10 * getResources().getDisplayMetrics().scaledDensity);
    }

    /** Oldest first; {@code current} is the session being looked at, or -1. */
    public void setData(int[] makes, int[] shots, String[] days, int current) {
        this.makes = makes;
        this.shots = shots;
        this.days = days;
        this.current = current;
        setContentDescription("This area over the last " + shots.length + " sessions");
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float slot = getWidth() / (float) Math.max(shots.length, 6), width = Math.min(slot - 6 * dp, 20 * dp);
        float bottom = getHeight() - 16 * dp, height = bottom - 16 * dp;
        for (int i = 0; i < shots.length; i++) {
            float x = slot * (i + 0.5f);
            boolean now = i == current;
            text.setColor(getContext().getColor(now ? R.color.text_primary : R.color.text_muted));
            float top = bottom;
            if (shots[i] > 0) {
                top = bottom - Math.max(3 * dp, height * makes[i] / shots[i]);
                // under 3 shots is too few to mean much: drawn pale
                bar.setColor(getContext().getColor(shots[i] < 3 ? R.color.surface_high : now ? R.color.action : R.color.bar_idle));
                canvas.drawRoundRect(x - width / 2, top, x + width / 2, bottom, 4 * dp, 4 * dp, bar);
            }
            canvas.drawText(shots[i] == 0 ? "–" : makes[i] + "/" + shots[i], x, top - 4 * dp, text);
            canvas.drawText(days[i], x, getHeight() - 3 * dp, text);
        }
    }
}
