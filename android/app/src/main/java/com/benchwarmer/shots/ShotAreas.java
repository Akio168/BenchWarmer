package com.benchwarmer.shots;

import java.util.List;

/**
 * The seven areas of the shot map, the numbers for each, and the spreading of marks that would hide one another.
 * "Left" and "right" are as drawn on the map (basket at the bottom). Plain Java.
 */
public final class ShotAreas {

    public enum Area {
        PAINT("Paint"), LEFT_MID("Left mid-range"), MIDDLE_MID("Middle mid-range"), RIGHT_MID("Right mid-range"),
        LEFT_THREE("Left three"), TOP_THREE("Top three"), RIGHT_THREE("Right three");

        private final String label;

        Area(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** A best area is only named from this many shots: fewer says more about luck than about the shooter. */
    public static final int MIN_FOR_BEST = 8;

    public static Area of(CourtModel court, double x, double y) {
        if (court.isInKey(x, y)) return Area.PAINT;
        // Angle seen from the basket; shots level with or behind it count as fully left or fully right.
        double angle = Math.toDegrees(Math.atan2(Math.max(y, 0), x));
        boolean three = court.isThreePoint(x, y);
        if (angle < 60) return three ? Area.RIGHT_THREE : Area.RIGHT_MID;
        if (angle <= 120) return three ? Area.TOP_THREE : Area.MIDDLE_MID;
        return three ? Area.LEFT_THREE : Area.LEFT_MID;
    }

    /** Makes and attempts per area. Shots from courts of different types can be added to the same tally. */
    public static final class Tally {
        private final int[] makes = new int[Area.values().length], shots = new int[Area.values().length];

        /** A position outside the court is a calibration error: it is left out. */
        public void add(CourtModel court, List<ShotMapStats.Spot> spots) {
            for (ShotMapStats.Spot s : spots) {
                if (!court.isOnCourt(s.x, s.y)) continue;
                int i = of(court, s.x, s.y).ordinal();
                shots[i]++;
                if (s.made) makes[i]++;
            }
        }

        public int makes(Area a) {
            return makes[a.ordinal()];
        }

        public int shots(Area a) {
            return shots[a.ordinal()];
        }

        public int totalMakes() {
            int n = 0;
            for (int m : makes) n += m;
            return n;
        }

        public int totalShots() {
            int n = 0;
            for (int s : shots) n += s;
            return n;
        }

        /**
         * The area with the highest percentage among those with at least {@link #MIN_FOR_BEST} shots. Null unless at least
         * two areas have that many: the only one would be "best" without having beaten anything.
         */
        public Area best() {
            Area best = null;
            int compared = 0;
            for (Area a : Area.values()) {
                if (shots(a) < MIN_FOR_BEST) continue;
                compared++;
                if (best == null || (long) makes(a) * shots(best) > (long) makes(best) * shots(a)) best = a;
            }
            return compared < 2 ? null : best;
        }

        /** The area shot from most, or null when there are no shots. */
        public Area busiest() {
            Area most = null;
            for (Area a : Area.values()) if (shots(a) > (most == null ? 0 : shots(most))) most = a;
            return most;
        }

        /** The area with the most misses, or null when nothing was missed. */
        public Area mostMisses() {
            Area most = null;
            int misses = 0;
            for (Area a : Area.values()) {
                if (shots(a) - makes(a) > misses) {
                    misses = shots(a) - makes(a);
                    most = a;
                }
            }
            return most;
        }
    }

    /**
     * Pushes points apart until none is closer than {@code minDistance} to another, or has moved {@code maxMove} from where
     * it really was. Used only for drawing, so that marks do not hide each other.
     *
     * @param points {x, y} pairs; not changed
     */
    public static double[][] spread(double[][] points, double minDistance, double maxMove) {
        double[][] p = new double[points.length][];
        for (int i = 0; i < p.length; i++) p[i] = points[i].clone();
        for (int round = 0; round < 120; round++) {
            boolean moved = false;
            for (int i = 0; i < p.length; i++) {
                for (int j = i + 1; j < p.length; j++) {
                    double dx = p[j][0] - p[i][0], dy = p[j][1] - p[i][1], d = Math.hypot(dx, dy);
                    if (d >= minDistance) continue;
                    double push = (minDistance - d) / 4;
                    if (d < 1e-6) {                         // exactly on top of each other: any direction, but a fixed one
                        dx = Math.cos(i + j);
                        dy = Math.sin(i + j);
                        d = 1;
                        push = minDistance / 2;
                    }
                    p[i][0] -= dx / d * push;
                    p[i][1] -= dy / d * push;
                    p[j][0] += dx / d * push;
                    p[j][1] += dy / d * push;
                    moved = true;
                }
            }
            for (int i = 0; i < p.length; i++) {
                double dx = p[i][0] - points[i][0], dy = p[i][1] - points[i][1], d = Math.hypot(dx, dy);
                if (d > maxMove) {
                    p[i][0] = points[i][0] + dx / d * maxMove;
                    p[i][1] = points[i][1] + dy / d * maxMove;
                }
            }
            if (!moved) break;
        }
        return p;
    }
}
