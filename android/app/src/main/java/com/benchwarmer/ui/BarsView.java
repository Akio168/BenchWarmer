package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.benchwarmer.R;

/** Plain counts as bars, oldest first, the newest one in amber with its number. */
public class BarsView extends View {

    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private int[] values = new int[0];

    public BarsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        label.setTypeface(Fonts.body(context));
        dp = getResources().getDisplayMetrics().density;
        label.setTextAlign(Paint.Align.CENTER);
        label.setTextSize(13 * dp);
        label.setColor(ContextCompat.getColor(context, R.color.text_primary));
    }

    public void setValues(int[] counts) {
        values = counts;
        setContentDescription(counts.length == 0 ? "No rounds yet" : "Last " + counts.length + " rounds, newest " + counts[counts.length - 1]);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (values.length == 0) return;
        int max = 1;
        for (int v : values) max = Math.max(max, v);
        float slot = getWidth() / (float) Math.max(values.length, 6), width = Math.min(slot - 4 * dp, 28 * dp);
        float bottom = getHeight(), height = bottom - 20 * dp;
        for (int i = 0; i < values.length; i++) {
            boolean newest = i == values.length - 1;
            float cx = slot * (i + 0.5f), top = bottom - Math.max(3 * dp, height * values[i] / max);
            bar.setColor(ContextCompat.getColor(getContext(), newest ? R.color.action : R.color.bar_idle));
            canvas.drawRoundRect(cx - width / 2, top, cx + width / 2, bottom, 4 * dp, 4 * dp, bar);
            if (newest) canvas.drawText(String.valueOf(values[i]), cx, top - 6 * dp, label);
        }
    }
}
