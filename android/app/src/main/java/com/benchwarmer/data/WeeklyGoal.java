package com.benchwarmer.data;

import com.benchwarmer.shots.CourtModel;

import java.util.ArrayList;
import java.util.List;

/**
 * The goals of the last seven days. Each position has its own three; without a position there is one, the number of shots.
 * Plain Java. To change a target or add a goal, edit {@link #forPosition}.
 */
public final class WeeklyGoal {

    private static final long WEEK_MS = 7L * 24 * 60 * 60 * 1000;

    /** What a goal counts. The court ones need shot positions, so they only move on a calibrated court. */
    private enum Count { SHOTS, MAKES, THREES, CORNER_THREES, MID_RANGE, PAINT }

    public final String label, tip;
    public final int done, target;
    /** True when the goal counts by court zone but none of this week's shots has a position. */
    public final boolean needsMap;

    private WeeklyGoal(String label, int done, int target, boolean needsMap, String tip) {
        this.label = label;
        this.done = done;
        this.target = target;
        this.needsMap = needsMap;
        this.tip = tip;
    }

    public boolean reached() {
        return done >= target;
    }

    public static List<WeeklyGoal> forPosition(String position, List<SessionRecord> sessions, long nowMillis) {
        List<WeeklyGoal> goals = new ArrayList<>();
        switch (position) {
            case "Guard":
                goals.add(goal("Shots", Count.SHOTS, 150, sessions, nowMillis, "Guards live on volume: three sessions of 50."));
                goals.add(goal("Three-pointers", Count.THREES, 50, sessions, nowMillis, "Finish each session with ten from behind the arc."));
                goals.add(goal("Makes", Count.MAKES, 70, sessions, nowMillis, "Slow down when two miss in a row."));
                break;
            case "Wing":
                goals.add(goal("Shots", Count.SHOTS, 120, sessions, nowMillis, "Two or three sessions across the week."));
                goals.add(goal("Corner threes", Count.CORNER_THREES, 25, sessions, nowMillis, "Alternate corners: left, then right."));
                goals.add(goal("Mid-range", Count.MID_RANGE, 35, sessions, nowMillis, "One dribble, then pull up between the key and the arc."));
                break;
            case "Big":
                goals.add(goal("Shots", Count.SHOTS, 100, sessions, nowMillis, "Two sessions of 50 will do it."));
                goals.add(goal("Shots in the paint", Count.PAINT, 60, sessions, nowMillis, "Work both sides of the basket, off the board."));
                goals.add(goal("Makes", Count.MAKES, 60, sessions, nowMillis, "Start close and step out only after five makes."));
                break;
            default:
                goals.add(goal("Shots", Count.SHOTS, 100, sessions, nowMillis, "Choose a position on your player card to get goals made for it."));
        }
        return goals;
    }

    private static WeeklyGoal goal(String label, Count count, int target, List<SessionRecord> sessions, long now, String tip) {
        int done = 0, located = 0;
        for (SessionRecord r : sessions) {
            if (now - r.startedAtMillis >= WEEK_MS) continue;
            if (count == Count.SHOTS) done += r.attempts;
            else if (count == Count.MAKES) done += r.makes;
            else {
                CourtModel court = new CourtModel(CourtModel.Type.fromName(r.court));
                for (SessionRecord.Spot s : r.spots) {
                    located++;
                    CourtModel.Zone z = court.zone(s.x, s.y);
                    if (count == Count.PAINT && z == CourtModel.Zone.PAINT
                            || count == Count.MID_RANGE && z == CourtModel.Zone.MID_RANGE
                            || count == Count.CORNER_THREES && z == CourtModel.Zone.CORNER_THREE
                            || count == Count.THREES && (z == CourtModel.Zone.THREE_POINT || z == CourtModel.Zone.CORNER_THREE)) done++;
                }
            }
        }
        boolean fromMap = count != Count.SHOTS && count != Count.MAKES;
        return new WeeklyGoal(label, done, target, fromMap && located == 0, tip);
    }
}
