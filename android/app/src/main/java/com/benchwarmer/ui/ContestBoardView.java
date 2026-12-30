package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

import com.benchwarmer.R;
import com.benchwarmer.shots.ContestRound;

/** A contest round at a glance: one row per spot, five balls and the spot's points. With no round it shows the empty rack. */
public class ContestBoardView extends View {

    private static final int ROW_DP = 36;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private ContestRound round = new ContestRound();

    public ContestBoardView(Context context, AttributeSet attrs) {
        super(context, attrs);
        text.setTypeface(Fonts.body(context));
        dp = getResources().getDisplayMetrics().density;
        ring.setStyle(Paint.Style.STROKE);
        text.setTextSize(14 * dp);
    }

    public void setRound(ContestRound shown) {
        round = shown;
        setContentDescription(round.count() == 0 ? "No contest round yet" : "Last contest round, " + round.points() + " points");
        invalidate();
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), Math.round(ContestRound.SPOTS * ROW_DP * dp));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float names = 100 * dp, points = 32 * dp, step = (getWidth() - names - points) / ContestRound.BALLS, radius = 11 * dp;
        for (int spot = 0; spot < ContestRound.SPOTS; spot++) {
            float y = (spot + 0.5f) * ROW_DP * dp;
            text.setColor(color(R.color.text_soft));
            text.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(ContestRound.SPOT_NAMES[spot], 0, y + 5 * dp, text);
            for (int ball = 0; ball < ContestRound.BALLS; ball++) {
                int i = spot * ContestRound.BALLS + ball;
                float x = names + step * (ball + 0.5f);
                if (i < round.count()) {
                    fill.setColor(color(round.made(i) ? R.color.make : R.color.miss));
                    canvas.drawCircle(x, y, radius, fill);
                }
                boolean money = ContestRound.moneyBall(i);
                ring.setColor(color(money ? R.color.action : R.color.bar_idle));
                ring.setStrokeWidth((money ? 3 : 1.5f) * dp);
                canvas.drawCircle(x, y, radius, ring);
            }
            if (round.count() > 0) {
                text.setTextAlign(Paint.Align.RIGHT);
                text.setColor(color(R.color.text_primary));
                canvas.drawText(String.valueOf(round.spotPoints(spot)), getWidth(), y + 5 * dp, text);
            }
        }
    }

    private int color(int id) {
        return ContextCompat.getColor(getContext(), id);
    }
}
