package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import androidx.core.content.ContextCompat;

import com.benchwarmer.R;
import com.benchwarmer.data.GameScoreStore;
import com.benchwarmer.shots.ContestRound;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
 * The result of a 3-point contest: a row of five balls per spot. A tap flips make/miss; holding a ball adds a shot the app did
 * not see, or removes one that was not a shot. The best score is kept when the sheet closes with all 25 balls in it.
 */
public final class ContestSheet {

    private static final int ROW_DP = 34;             // five rows must fit on a phone held sideways

    private final Context context;
    private final ContestRound round;
    private final float dp;
    private final LinearLayout rows;
    private AlertDialog dialog;                       // its title carries the total, to leave the height for the five rows

    private ContestSheet(Context context, ContestRound round) {
        this.context = context;
        this.round = round;
        dp = context.getResources().getDisplayMetrics().density;
        rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(px(24), 0, px(24), 0);
    }

    /** @param keep false for a made-up round: nothing is stored */
    public static void show(Context context, ContestRound round, boolean keep, Runnable onClose) {
        ContestSheet sheet = new ContestSheet(context, round);
        ScrollView scroll = new ScrollView(context);
        scroll.addView(sheet.rows);
        sheet.dialog = new MaterialAlertDialogBuilder(context)
                .setTitle("3-point contest")
                .setView(scroll)
                .setPositiveButton("Done", null)
                .setOnDismissListener(d -> {
                    if (keep && round.full()) {
                        GameScoreStore store = new GameScoreStore(context);
                        store.submitContest(round.points());
                        store.saveLastContest(round.code());
                    }
                    onClose.run();
                })
                .show();
        sheet.fill();
    }

    private void fill() {
        rows.removeAllViews();
        for (int spot = 0; spot < ContestRound.SPOTS; spot++) {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(text(ContestRound.SPOT_NAMES[spot], 14), new LinearLayout.LayoutParams(0, px(ROW_DP), 1));
            for (int ball = 0; ball < ContestRound.BALLS; ball++) row.addView(ball(spot * ContestRound.BALLS + ball));
            TextView points = text(String.valueOf(round.spotPoints(spot)), 18);
            points.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            row.addView(points, new LinearLayout.LayoutParams(px(40), px(ROW_DP)));
            rows.addView(row);
        }
        int best = new GameScoreStore(context).bestContest();
        String line = round.points() + " points";
        if (!round.full()) line += " · " + round.count() + "/25 seen, hold to add";
        else if (round.points() > best) line += " · new best";
        else line += " · best " + best;
        dialog.setTitle(line);
    }

    /** One ball: filled green = make, filled red = miss, empty = not taken. Money balls have an amber ring. */
    private TextView ball(int index) {
        boolean taken = index < round.count();
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(!taken ? 0 : color(round.made(index) ? R.color.make : R.color.miss));
        circle.setStroke(px(ContestRound.moneyBall(index) ? 3 : 1), color(ContestRound.moneyBall(index) ? R.color.action : R.color.text_muted));
        TextView v = new TextView(context);
        v.setBackground(new InsetDrawable(circle, px(6), px(4), px(6), px(4)));    // the touch area is bigger than the ball
        v.setContentDescription("Shot " + (index + 1) + (!taken ? " not taken" : round.made(index) ? " make" : " miss"));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(px(38), px(ROW_DP));
        v.setLayoutParams(size);
        v.setOnClickListener(x -> {
            if (index < round.count()) round.flip(index);
            else round.insert(round.count(), true);
            fill();
        });
        v.setOnLongClickListener(x -> {
            edit(index);
            return true;
        });
        return v;
    }

    private void edit(int index) {
        boolean taken = index < round.count();
        String[] choices = taken ? new String[]{"Add a missed-by-app MAKE before", "Add a missed-by-app MISS before", "Remove (not a shot)"}
                : new String[]{"Add a MAKE", "Add a MISS"};
        new MaterialAlertDialogBuilder(context)
                .setTitle("Shot " + (index + 1))
                .setItems(choices, (d, which) -> {
                    if (which == 2) round.remove(index);
                    else round.insert(index, which == 0);
                    fill();
                })
                .show();
    }

    private TextView text(String s, int sp) {
        TextView v = new TextView(context);
        v.setText(s);
        v.setTextSize(sp);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setTextColor(color(R.color.text_primary));
        return v;
    }

    private int color(int id) {
        return ContextCompat.getColor(context, id);
    }

    private int px(int dips) {
        return Math.round(dips * dp);
    }
}
