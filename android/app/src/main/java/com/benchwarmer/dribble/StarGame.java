package com.benchwarmer.dribble;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * The rules of the star game. Stars fall from the top; a hand circle touching a star catches it. A catch scores only while the dribble is
 * live (points only count while dribbling); a star touched while the dribble is dead disappears without points. Every {@code levelSeconds}
 * the stars get faster, appear more often and shrink.
 *
 * Space: y runs 0 (top) .. 1 (bottom) in picture heights, x runs 0 .. aspect (picture width / picture height). Positions are in DISPLAY space (already
 * mirrored for the front camera). Plain Java, no Android; tested in StarGameTest.
 */
public final class StarGame {

    private static final double MAX_DT = 0.25;       // a long pause (the app was busy) must not teleport the stars
    private static final double RETRY_SEC = 0.1;     // when the screen is full, try to spawn again soon

    /** A hand circle (display space). */
    public static final class Hand {
        public final double x, y, radius;

        public Hand(double x, double y, double radius) {
            this.x = x;
            this.y = y;
            this.radius = radius;
        }
    }

    public enum EventType { SPAWNED, CAUGHT, CAUGHT_DEAD, MISSED }

    /** Something that happened in one update (for the recording and for effects on the screen). */
    public static final class Event {
        public final EventType type;
        public final int starId;
        public final double t, x, y;
        public final int points;

        Event(EventType type, int starId, double t, double x, double y, int points) {
            this.type = type;
            this.starId = starId;
            this.t = t;
            this.x = x;
            this.y = y;
            this.points = points;
        }
    }

    /** Immutable picture of the game for the screen. NaN times mean "never". */
    public static final class Snapshot {
        public final double[] starX, starY, starRadius;
        public final int score, level, caught, missed;
        public final double lastCatchT, lastCatchX, lastCatchY, lastDeadCatchT;
        public final boolean over;

        Snapshot(double[] sx, double[] sy, double[] sr, int score, int level, int caught, int missed,
                 double lastCatchT, double lastCatchX, double lastCatchY, double lastDeadCatchT, boolean over) {
            this.starX = sx;
            this.starY = sy;
            this.starRadius = sr;
            this.score = score;
            this.level = level;
            this.caught = caught;
            this.missed = missed;
            this.lastCatchT = lastCatchT;
            this.lastCatchX = lastCatchX;
            this.lastCatchY = lastCatchY;
            this.lastDeadCatchT = lastDeadCatchT;
            this.over = over;
        }
    }

    private static final class Star {
        final int id;
        final double x, radius, speed;
        double y;

        Star(int id, double x, double y, double radius, double speed) {
            this.id = id;
            this.x = x;
            this.y = y;
            this.radius = radius;
            this.speed = speed;
        }
    }

    private final StarGameConfig cfg;
    private final double aspect;
    private final Random random;
    private final List<Star> stars = new ArrayList<>();
    private boolean started, over;
    private double startT, lastT, nextSpawnT;
    private int nextId, score, caught, missed;
    private double lastCatchT = Double.NaN, lastCatchX = Double.NaN, lastCatchY = Double.NaN, lastDeadCatchT = Double.NaN;
    private double winXMin, winXMax, winYMin = 0.0, winYMax = 1.0;      // the part of the picture the player can SEE (default: all of it)

    /** @param aspect picture width / picture height of the upright analysis frame */
    public StarGame(StarGameConfig cfg, double aspect) {
        this.cfg = cfg;
        this.aspect = aspect;
        this.random = new Random(cfg.seed);
        this.winXMax = aspect;
    }

    /**
     * Limits the game to the part of the picture that is visible on the screen (the preview is a centre crop of the camera picture), in the same
     * units as the rest of the game. Stars appear at the top edge of the window, are missed at its bottom edge, and fall at a speed that is a
     * fraction of the WINDOW height per second. Call before {@link #start}.
     */
    public void setWindow(double xMin, double xMax, double yMin, double yMax) {
        winXMin = xMin;
        winXMax = xMax;
        winYMin = yMin;
        winYMax = yMax;
    }

    /** Begins a round at time {@code t} (seconds). Can be called again for a new round. */
    public void start(double t) {
        stars.clear();
        random.setSeed(cfg.seed);
        started = true;
        over = false;
        startT = t;
        lastT = t;
        nextSpawnT = t + cfg.firstSpawnDelay;
        nextId = 0;
        score = 0;
        caught = 0;
        missed = 0;
        lastCatchT = Double.NaN;
        lastCatchX = Double.NaN;
        lastCatchY = Double.NaN;
        lastDeadCatchT = Double.NaN;
    }

    public double speedAt(int level) {
        return cfg.baseSpeed * Math.pow(cfg.speedGrowth, level);
    }

    public double radiusAt(int level) {
        return Math.max(cfg.minStarRadius, cfg.starRadius * Math.pow(cfg.radiusShrink, level));
    }

    public double spawnIntervalAt(int level) {
        return Math.max(cfg.minSpawnInterval, cfg.spawnInterval * Math.pow(cfg.spawnShrink, level));
    }

    private int levelAt(double t) {
        int level = (int) Math.floor((t - startT) / cfg.levelSeconds);
        return Math.max(0, Math.min(cfg.maxLevel, level));
    }

    /**
     * Moves the game to time {@code t}.
     *
     * @param hands the hand circles right now (may be empty or null)
     * @param live  is the dribble live? (from DribbleCounter.isLive)
     * @return what happened in this update
     */
    public List<Event> update(double t, List<Hand> hands, boolean live) {
        List<Event> events = new ArrayList<>();
        if (!started || over) return events;
        if (t - startT >= cfg.roundSeconds) {
            over = true;
            return events;
        }
        List<Hand> hs = hands == null ? Collections.<Hand>emptyList() : hands;
        double dt = Math.min(MAX_DT, Math.max(0.0, t - lastT));
        lastT = t;
        int level = levelAt(t);

        for (Star s : stars) s.y += s.speed * dt;

        if (t >= nextSpawnT) {
            if (stars.size() < cfg.maxStars) {
                Star s = spawn(level);
                events.add(new Event(EventType.SPAWNED, s.id, t, s.x, s.y, 0));
                nextSpawnT = t + spawnIntervalAt(level);
            } else {
                nextSpawnT = t + RETRY_SEC;
            }
        }

        Iterator<Star> it = stars.iterator();
        while (it.hasNext()) {
            Star s = it.next();
            boolean touched = false;
            for (Hand h : hs) {
                if (Math.hypot(h.x - s.x, h.y - s.y) <= h.radius + s.radius) {
                    touched = true;
                    break;
                }
            }
            if (touched) {
                it.remove();
                if (live) {
                    score += cfg.pointsPerStar;
                    caught++;
                    lastCatchT = t;
                    lastCatchX = s.x;
                    lastCatchY = s.y;
                    events.add(new Event(EventType.CAUGHT, s.id, t, s.x, s.y, cfg.pointsPerStar));
                } else {
                    lastDeadCatchT = t;
                    events.add(new Event(EventType.CAUGHT_DEAD, s.id, t, s.x, s.y, 0));
                }
            } else if (s.y - s.radius > winYMax) {
                it.remove();
                missed++;
                events.add(new Event(EventType.MISSED, s.id, t, s.x, s.y, 0));
            }
        }
        return events;
    }

    private Star spawn(int level) {
        double x = winXMin + (winXMax - winXMin) * (cfg.bandMin + random.nextDouble() * (cfg.bandMax - cfg.bandMin));
        double r = radiusAt(level);
        Star s = new Star(nextId++, x, winYMin - r, r, speedAt(level) * (winYMax - winYMin));
        stars.add(s);
        return s;
    }

    public boolean isOver() {
        return over;
    }

    public int score() {
        return score;
    }

    public Snapshot snapshot(double t) {
        int n = stars.size();
        double[] sx = new double[n], sy = new double[n], sr = new double[n];
        for (int i = 0; i < n; i++) {
            Star s = stars.get(i);
            sx[i] = s.x;
            sy[i] = s.y;
            sr[i] = s.radius;
        }
        return new Snapshot(sx, sy, sr, score, started ? levelAt(t) : 0, caught, missed, lastCatchT, lastCatchX, lastCatchY, lastDeadCatchT, over);
    }
}
