package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.R;

import java.util.ArrayList;
import java.util.List;

/** One row per area: name, a bar, an optional tick to compare with, and the numbers. */
public class AreaBarsView extends View {

    public static final class Row {
        final String name, value;
        final float part, tick;                 // 0-1; negative = none
        final boolean misses;

        public Row(String name, String value, float part, float tick, boolean misses) {
            this.name = name;
            this.value = value;
            this.part = part;
            this.tick = tick;
            this.misses = misses;
        }
    }

    private static final int ROW_DP = 30;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private List<Row> rows = new ArrayList<>();

    public AreaBarsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        text.setTypeface(Fonts.body(context));
        dp = getResources().getDisplayMetrics().density;
        text.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
        text.setColor(context.getColor(R.color.text_primary));
    }

    public void setRows(List<Row> shown) {
        rows = shown;
        StringBuilder said = new StringBuilder();
        for (Row r : rows) said.append(r.name).append(' ').append(r.value).append(". ");
        setContentDescription(said);
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), Math.round(rows.size() * ROW_DP * dp));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float from = getWidth() * 0.41f, to = getWidth() * 0.74f, half = 4 * dp;
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            float y = (i + 0.5f) * ROW_DP * dp;
            text.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(r.name, 0, y + 5 * dp, text);
            text.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(r.value, getWidth(), y + 5 * dp, text);
            paint.setColor(getContext().getColor(R.color.surface_high));
            canvas.drawRoundRect(from, y - half, to, y + half, half, half, paint);
            if (r.part > 0) {
                paint.setColor(getContext().getColor(r.misses ? R.color.miss : R.color.action));
                canvas.drawRoundRect(from, y - half, from + Math.max(2 * half, (to - from) * r.part), y + half, half, half, paint);
            }
            if (r.tick >= 0) {
                paint.setColor(getContext().getColor(R.color.text_primary));
                float x = from + (to - from) * r.tick;
                canvas.drawRect(x - dp, y - 9 * dp, x + dp, y + 9 * dp, paint);
            }
        }
    }
}
