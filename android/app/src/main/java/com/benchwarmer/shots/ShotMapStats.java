package com.benchwarmer.shots;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Shot locations of a session and their per-zone totals (paint, mid-range, 3-point, corner 3). Plain Java.
 * A shot whose spot falls outside the court counts in "Off court" (usually a sign of a poor calibration).
 */
public final class ShotMapStats {

    /** One located shot: where it was taken from (metres, basket at the origin) and whether it went in. */
    public static final class Spot {
        public final double x, y;
        public final boolean made;

        public Spot(double x, double y, boolean made) {
            this.x = x;
            this.y = y;
            this.made = made;
        }
    }

    /** Makes and attempts in one zone. */
    public static final class ZoneCount {
        public int makes, attempts;

        public String text() {
            return attempts == 0 ? "-" : String.format(Locale.US, "%d/%d  %.0f%%", makes, attempts, 100.0 * makes / attempts);
        }
    }

    private final CourtModel court;
    private final List<Spot> spots = new ArrayList<>();

    public ShotMapStats(CourtModel court) {
        this.court = court;
    }

    public void add(Spot s) {
        spots.add(s);
    }

    public List<Spot> spots() {
        return spots;
    }

    public Map<CourtModel.Zone, ZoneCount> byZone() {
        Map<CourtModel.Zone, ZoneCount> m = new EnumMap<>(CourtModel.Zone.class);
        for (CourtModel.Zone z : CourtModel.Zone.values()) m.put(z, new ZoneCount());
        for (Spot s : spots) {
            ZoneCount c = m.get(court.zone(s.x, s.y));
            c.attempts++;
            if (s.made) c.makes++;
        }
        return m;
    }

    /** Points per shot-attempt style summary: 2-point and 3-point percentages, e.g. "2PT 12/20 60%   3PT 4/11 36%". */
    public String twoThreeText() {
        int m2 = 0, a2 = 0, m3 = 0, a3 = 0;
        for (Spot s : spots) {
            if (!court.isOnCourt(s.x, s.y)) continue;
            if (court.isThreePoint(s.x, s.y)) {
                a3++;
                if (s.made) m3++;
            } else {
                a2++;
                if (s.made) m2++;
            }
        }
        return String.format(Locale.US, "2PT %s   3PT %s", frac(m2, a2), frac(m3, a3));
    }

    private static String frac(int m, int a) {
        return a == 0 ? "-" : String.format(Locale.US, "%d/%d %.0f%%", m, a, 100.0 * m / a);
    }
}
