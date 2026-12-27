package com.benchwarmer.data;

/** One short dribble drill a day, taken in turn from a fixed list. All are timed rounds, which the app can count. Plain Java. */
public final class Drill {

    public final String title, how;
    public final int seconds;

    private Drill(String title, String how, int seconds) {
        this.title = title;
        this.how = how;
        this.seconds = seconds;
    }

    private static final Drill[] ALL = {
            new Drill("Weak hand only", "30 seconds, eyes up", 30),
            new Drill("Low and fast", "30 seconds, keep the ball below your knee", 30),
            new Drill("Switch hands", "60 seconds, cross over every 5 bounces", 60),
            new Drill("Eyes on the wall", "60 seconds, never look at the ball", 60),
            new Drill("Waist high", "30 seconds, as hard as you can control", 30),
    };

    public static int count() {
        return ALL.length;
    }

    /** @param day any day number, such as days since 1970 */
    public static Drill forDay(long day) {
        return ALL[(int) Math.floorMod(day, (long) ALL.length)];
    }
}
