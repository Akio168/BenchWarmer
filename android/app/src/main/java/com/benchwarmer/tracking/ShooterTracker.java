package com.benchwarmer.tracking;

import com.benchwarmer.ml.Detection;

import java.util.ArrayList;
import java.util.List;

/**
 * Follows the people in the picture and decides which one is the SHOOTER.
 *
 * Several people may be on the court (a rebounder, a friend watching). The detector gives a fresh list of
 * "person" boxes every frame without telling who is who, so this class:
 *  1. matches each new box to a person seen before (close to where they were) and keeps a track for them,
 *  2. scores each track by how often the BALL was near that person (in their hands or just above their head),
 *     with a memory of about 2 seconds,
 *  3. calls the best-scoring person the shooter, and only changes its mind when another person is clearly
 *     better (hysteresis), so the skeleton doesn't jump between people,
 *  4. keeps reporting the shooter's last box for a short while when the detector misses them for a few frames.
 *
 * Plain Java, no Android: tested with simulated sessions (ShooterTrackingReportTest).
 */
public final class ShooterTracker {

    public static final class Config {
        /** A box is the same person if it overlaps the track like this (IoU), or its centre is this close (in box sizes). */
        public double matchIou = 0.15;
        public double matchCentreDistance = 0.6;
        /** A track not seen for this long is forgotten. */
        public double dropAfterSec = 1.0;
        /** After the shooter was last seen, keep reporting their last box for this long. */
        public double holdSec = 0.7;
        /** How long the "ball was near me" memory lasts. */
        public double scoreTimeConstantSec = 2.0;
        /** Another person must score this much higher than the current shooter to take over. */
        public double switchMargin = 0.25;
        /**
         * The ball only counts as "near a person" while it is slow: held, carried or just released. A ball
         * flying past someone (a shot, a pass) doesn't. Measured in person heights per second.
         */
        public double maxBallSpeed = 2.0;
        /** How fast a track's box follows new detections (1 = jump straight to the newest). */
        public double boxSmoothing = 0.6;
    }

    private static final class Track {
        final int id;
        double cx, cy, w, h;
        double lastSeenT;
        double nearScore;

        Track(int id, Detection d, double t) {
            this.id = id;
            cx = (d.left + d.right) / 2.0;
            cy = (d.top + d.bottom) / 2.0;
            w = d.width();
            h = d.height();
            lastSeenT = t;
        }
    }

    private final Config cfg;
    private final List<Track> tracks = new ArrayList<>();
    private int nextId = 1;
    private int shooterId = -1;
    private int switches = 0;
    private double lastT = Double.NaN;

    public ShooterTracker() {
        this(new Config());
    }

    public ShooterTracker(Config cfg) {
        this.cfg = cfg;
    }

    /**
     * @param t       frame time in seconds
     * @param persons this frame's "person" detections (any other labels are ignored)
     * @param ball    where the ball is (tracked or detected), or null if unknown
     * @return the shooter's box, or null if there is no shooter right now
     */
    public Detection update(double t, List<Detection> persons, TrackPoint ball) {
        double dt = Double.isNaN(lastT) ? 0 : Math.max(0, t - lastT);
        lastT = t;

        // 1. Match detections to tracks (greedy, closest first).
        List<Detection> dets = new ArrayList<>();
        for (Detection d : persons) if ("person".equals(d.label)) dets.add(d);
        boolean[] used = new boolean[dets.size()];
        List<Track> matched = new ArrayList<>();
        while (true) {
            Track bestT = null;
            int bestD = -1;
            double bestCost = Double.MAX_VALUE;
            for (Track tr : tracks) {
                if (matched.contains(tr)) continue;
                for (int i = 0; i < dets.size(); i++) {
                    if (used[i]) continue;
                    double cost = matchCost(tr, dets.get(i));
                    if (cost < bestCost) {
                        bestCost = cost;
                        bestT = tr;
                        bestD = i;
                    }
                }
            }
            if (bestT == null || bestCost >= 1e8) break;
            used[bestD] = true;
            matched.add(bestT);
            Detection d = dets.get(bestD);
            double a = cfg.boxSmoothing;
            bestT.cx += a * ((d.left + d.right) / 2.0 - bestT.cx);
            bestT.cy += a * ((d.top + d.bottom) / 2.0 - bestT.cy);
            bestT.w += a * (d.width() - bestT.w);
            bestT.h += a * (d.height() - bestT.h);
            bestT.lastSeenT = t;
        }
        // 2. New people.
        for (int i = 0; i < dets.size(); i++) if (!used[i]) tracks.add(new Track(nextId++, dets.get(i), t));
        // 3. Forget people who left.
        tracks.removeIf(tr -> t - tr.lastSeenT > cfg.dropAfterSec);
        if (shooterId >= 0 && find(shooterId) == null) shooterId = -1;

        // 4. "The ball was near me" memory (only updated while the ball is known).
        if (ball != null) {
            double k = 1 - Math.exp(-dt / cfg.scoreTimeConstantSec);
            for (Track tr : tracks) {
                if (t - tr.lastSeenT > 1e-9) continue;               // only people we see right now
                tr.nearScore += k * ((ballNear(tr, ball, cfg.maxBallSpeed) ? 1.0 : 0.0) - tr.nearScore);
            }
        }

        // 5. Pick the shooter (with hysteresis).
        Track best = null;
        for (Track tr : tracks) {
            if (t - tr.lastSeenT > 1e-9) continue;
            if (best == null || tr.nearScore + 0.001 * tr.h > best.nearScore + 0.001 * best.h) best = tr;
        }
        Track current = shooterId >= 0 ? find(shooterId) : null;
        if (best != null && (current == null || (best != current && best.nearScore > current.nearScore + cfg.switchMargin))) {
            if (current != null) switches++;
            shooterId = best.id;
            current = best;
        }

        // 6. Report the shooter's box (also for a short while after they were last seen).
        if (current == null || t - current.lastSeenT > cfg.holdSec) return null;
        return new Detection(2, "person", 1f, (float) (current.cx - current.w / 2), (float) (current.cy - current.h / 2),
                (float) (current.cx + current.w / 2), (float) (current.cy + current.h / 2));
    }

    /** How different a detection is from a track (small = same person); 1e9 = not the same person. */
    private double matchCost(Track tr, Detection d) {
        double dcx = (d.left + d.right) / 2.0, dcy = (d.top + d.bottom) / 2.0;
        double size = Math.max(Math.max(tr.w, tr.h), Math.max(d.width(), d.height()));
        double dist = Math.hypot(dcx - tr.cx, dcy - tr.cy) / size;
        Detection tb = new Detection(2, "person", 1f, (float) (tr.cx - tr.w / 2), (float) (tr.cy - tr.h / 2),
                (float) (tr.cx + tr.w / 2), (float) (tr.cy + tr.h / 2));
        boolean same = Detection.iou(tb, d) >= cfg.matchIou || dist < cfg.matchCentreDistance;
        return same ? dist : 1e9;
    }

    /** Ball in the person's hands or just above their head: within the box width, from 1.2 box heights above to the bottom. */
    private static boolean ballNear(Track tr, TrackPoint ball, double maxSpeedHeightsPerSec) {
        if (Math.hypot(ball.vx, ball.vy) > maxSpeedHeightsPerSec * tr.h) return false;      // flying past
        return Math.abs(ball.x - tr.cx) <= 0.9 * tr.w && ball.y >= tr.cy - 0.5 * tr.h - 1.2 * tr.h && ball.y <= tr.cy + 0.5 * tr.h;
    }

    private Track find(int id) {
        for (Track tr : tracks) if (tr.id == id) return tr;
        return null;
    }

    public int shooterId() {
        return shooterId;
    }

    /** How many times the shooter was changed from one person to another (a change that was needed counts too). */
    public int switchCount() {
        return switches;
    }

    public void reset() {
        tracks.clear();
        shooterId = -1;
        switches = 0;
        lastT = Double.NaN;
    }
}
