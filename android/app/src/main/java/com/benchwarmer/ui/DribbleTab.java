package com.benchwarmer.ui;

import android.app.Activity;
import android.content.Intent;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import com.benchwarmer.DribbleActivity;
import com.benchwarmer.R;
import com.benchwarmer.data.Drill;
import com.benchwarmer.data.GameScoreStore;
import com.google.android.material.button.MaterialButtonToggleGroup;

import java.util.TimeZone;

/** The Dribble tab: choose a kind of round, see your best and your last rounds, start. Today's drill starts with one tap. */
public final class DribbleTab {

    private final Activity screen;
    private final GameScoreStore scores;
    private final MaterialButtonToggleGroup modes, lengths;
    private final Runnable onStarted;

    /** @param onStarted called when a round is opened from here */
    public DribbleTab(Activity screen, Runnable onStarted) {
        this.screen = screen;
        this.onStarted = onStarted;
        scores = new GameScoreStore(screen);
        modes = screen.findViewById(R.id.dribbleMode);
        lengths = screen.findViewById(R.id.dribbleSeconds);
        if (modes.getCheckedButtonId() == View.NO_ID) modes.check(R.id.modeDribbleTimed);
        if (lengths.getCheckedButtonId() == View.NO_ID) lengths.check(R.id.seconds30);
        modes.addOnButtonCheckedListener((g, id, on) -> {
            if (on) refresh();
        });
        lengths.addOnButtonCheckedListener((g, id, on) -> {
            if (on) refresh();
        });
        screen.findViewById(R.id.startDribble).setOnClickListener(v -> open(mode(), seconds()));
    }

    /** The names match {@code dribble.DribbleMode}, which the trainer screen reads. */
    private String mode() {
        int id = modes.getCheckedButtonId();
        return id == R.id.modeDribbleFree ? "FREE" : id == R.id.modeDribbleStars ? "GAME" : "TIMED";
    }

    private int seconds() {
        return lengths.getCheckedButtonId() == R.id.seconds60 ? 60 : 30;
    }

    private void open(String mode, int seconds) {
        onStarted.run();
        screen.startActivity(new Intent(screen, DribbleActivity.class)
                .putExtra(DribbleActivity.EXTRA_MODE, mode).putExtra(DribbleActivity.EXTRA_SECONDS, seconds));
    }

    /** Redraws from what is stored; call when the screen comes back. */
    public void refresh() {
        String mode = mode();
        boolean timed = mode.equals("TIMED");
        lengths.setVisibility(timed ? View.VISIBLE : View.GONE);
        int[] last = scores.lastRounds(mode, timed ? seconds() : 0, 6);
        int big = timed ? scores.bestTimed(seconds()) : mode.equals("GAME") ? scores.best() : last.length == 0 ? 0 : last[last.length - 1];
        boolean none = big == 0 && last.length == 0;                       // nothing played yet: say what to do, not "--"
        TextView best = text(R.id.dribbleBestBig);
        best.setText(!none ? String.valueOf(big) : timed ? "No " + seconds() + " s score yet"
                : mode.equals("GAME") ? "No star score yet" : "No free session yet");
        best.setTextSize(none ? 28 : 48);
        text(R.id.dribbleBestSmall).setText(none ? "Play one round to set it. Your last rounds show here too."
                : timed ? "Most dribbles in " + seconds() + " seconds"
                : mode.equals("GAME") ? "Best star score" : "Dribbles in your last free session");
        screen.findViewById(R.id.dribbleRounds).setVisibility(none ? View.GONE : View.VISIBLE);
        BarsView bars = screen.findViewById(R.id.dribbleBars);
        bars.setValues(last);
        bars.setVisibility(last.length == 0 ? View.GONE : View.VISIBLE);
        screen.findViewById(R.id.dribbleBarsEmpty).setVisibility(last.length == 0 ? View.VISIBLE : View.GONE);
        ((Button) screen.findViewById(R.id.startDribble))
                .setText(timed ? "Start " + seconds() + " s round" : mode.equals("GAME") ? "Start star game" : "Start free dribble");

        long now = System.currentTimeMillis();
        Drill drill = Drill.forDay((now + TimeZone.getDefault().getOffset(now)) / 86_400_000L);
        int drillBest = scores.bestTimed(drill.seconds);
        text(R.id.drillTitle).setText(drill.title);
        text(R.id.drillHow).setText(drill.how + (drillBest > 0 ? ". Your best in this length is " + drillBest + "." : "."));
        screen.findViewById(R.id.drillCard).setOnClickListener(v -> open("TIMED", drill.seconds));
    }

    private TextView text(int id) {
        return screen.findViewById(id);
    }
}
