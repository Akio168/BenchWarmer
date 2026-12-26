package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/** A sleeveless basketball jersey with the player's number on it, drawn with Canvas on a 100 x 110 grid. */
public class JerseyView extends View {

    private final Paint cloth = new Paint(Paint.ANTI_ALIAS_FLAG), trim = new Paint(Paint.ANTI_ALIAS_FLAG), digits = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shirt = new Path();
    private String number = "?";

    public JerseyView(Context context, AttributeSet attrs) {
        super(context, attrs);
        cloth.setColor(0xFFFFBC3D);
        trim.setColor(0xFF1C1B18);
        trim.setStyle(Paint.Style.STROKE);
        trim.setStrokeWidth(4);
        trim.setStrokeJoin(Paint.Join.ROUND);
        digits.setColor(0xFF1C1B18);
        digits.setTextAlign(Paint.Align.CENTER);
        digits.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        digits.setTextSize(44);
        shirt.moveTo(24, 6);
        shirt.lineTo(37, 6);
        shirt.quadTo(50, 30, 63, 6);          // neck
        shirt.lineTo(76, 6);
        shirt.quadTo(73, 38, 92, 46);         // right arm hole
        shirt.lineTo(90, 104);
        shirt.quadTo(50, 110, 10, 104);       // hem
        shirt.lineTo(8, 46);
        shirt.quadTo(27, 38, 24, 6);          // left arm hole
        shirt.close();
    }

    /** -1 shows a question mark: no number yet. */
    public void setNumber(int n) {
        number = n < 0 ? "?" : String.valueOf(n);
        setContentDescription(n < 0 ? "Jersey without a number" : "Jersey number " + n);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float unit = Math.min(getWidth() / 100f, getHeight() / 112f);
        canvas.translate((getWidth() - 100 * unit) / 2f, (getHeight() - 112 * unit) / 2f);
        canvas.scale(unit, unit);
        canvas.drawPath(shirt, cloth);
        canvas.drawPath(shirt, trim);
        canvas.drawText(number, 50, 78, digits);
    }
}
