package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.benchwarmer.R;

/** One measure on a line: the usual range as a thick grey stretch and one marker for a shooter's value. */
public class RangeBarView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private float min, max = 1, low, high, value;

    public RangeBarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = getResources().getDisplayMetrics().density;
    }

    /** @param min,max the ends of the line; low,high the usual range; value where the marker goes */
    public void set(float min, float max, float low, float high, float value) {
        this.min = min;
        this.max = max;
        this.low = low;
        this.high = high;
        this.value = value;
        invalidate();
    }

    private float x(float v) {
        float pad = 8 * dp;
        return pad + (getWidth() - 2 * pad) * Math.max(0, Math.min(1, (v - min) / (max - min)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float y = getHeight() / 2f, half = 3 * dp;
        paint.setColor(ContextCompat.getColor(getContext(), R.color.hairline));
        canvas.drawRoundRect(x(min), y - half, x(max), y + half, half, half, paint);
        paint.setColor(ContextCompat.getColor(getContext(), R.color.bar_idle));
        canvas.drawRoundRect(x(low), y - half, x(high), y + half, half, half, paint);
        paint.setColor(ContextCompat.getColor(getContext(), R.color.action));
        canvas.drawCircle(x(value), y, 7 * dp, paint);
    }
}
