package com.benchwarmer.shots;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.TrackPoint;

/**
 * Decides attempts and makes/misses from the tracked ball and the rim box.
 *
 * It's a "state machine": it is always in one phase, and each frame's data can move it to the next.
 *
 *   IDLE ──ball rises above the rim──▶ IN_FLIGHT ──enters the ring going DOWN (centre part)──▶ IN_RIM
 *                                         │                                                    │
 *                timeout, or ball seen below the rim without entering the ring   ball appears under the rim
 *                (unless it "rolled in", see below)                                or vanishes into the net
 *                                         ▼                                                    ▼
 *                                       MISS ◀──── ball pops back up / rolls out ───────────  MAKE
 *   After MISS/MAKE: COOLDOWN (wait for the ball to come back down) → IDLE.
 *
 * "Rolled in": a ball that bounced/rolled on the rim (or came off the backboard) and then drops
 * in slowly never passes the fast "enters the ring" check. It still counts as a make if it was
 * last seen at ring height in the middle of the rim and dropped below the rim under the middle.
 *
 * "Through the net, unseen": with the rim near the top of the picture, a high shot leaves the
 * frame, comes back just above the rim and vanishes into the net, so it's never seen entering.
 * It's a make if it was last seen ABOVE the rim, not seen at all while passing the rim box, and
 * next seen just under the net, close to the middle. (A ball coming down in front of or beside
 * the net stays visible, or lands further out.)
 *
 * Image coordinates: y grows DOWNWARD, so "above the rim" means a SMALLER y.
 * Plain Java (no Android) → tested with simulated ball paths in ShotDetectorTest.
 */
public final class ShotDetector {

    public enum Phase { IDLE, IN_FLIGHT, IN_RIM, COOLDOWN }

    private final ShotConfig cfg;
    private boolean atCentre;                                      // camera at half court: see ShotConfig.minTrackHitsAtCentre
    private Phase phase = Phase.IDLE;
    private TrackPoint prev;              // previous tracked point (measured or predicted)
    private double attemptTime, inRimTime, cooldownStart;
    private double lastMeasuredTime = Double.NaN;
    private TrackPoint lastMeasured;
    private TrackPoint lastSeenAboveBottom; // last measured point not yet below the rim box bottom
    private double lastRimContactTime = Double.NaN; // last time the ball was SEEN around the rim

    public ShotDetector() {
        this(new ShotConfig());
    }

    /** Tells the detector where the camera stands (the centre view needs a different minimum of ball sightings). */
    public void setAtCentre(boolean centre) {
        this.atCentre = centre;
    }

    public ShotDetector(ShotConfig cfg) {
        this.cfg = cfg;
    }

    public Phase phase() {
        return phase;
    }

    /**
     * Feed one frame.
     *
     * @param t    frame time in seconds
     * @param ball tracked ball (from BallTracker), or null if there is no track
     * @param rim  rim box (from RimTracker), or null if no rim is known yet
     * @return a finished shot, or null if nothing was decided this frame
     */
    public ShotEvent update(double t, TrackPoint ball, Detection rim) {
        if (ball != null && ball.measured) {
            lastMeasuredTime = t;
            lastMeasured = ball;
        }
        if (rim == null) {                 // can't judge anything without knowing where the hoop is
            prev = ball;
            return null;
        }
        double rimCx = (rim.left + rim.right) / 2.0;
        double rimW = rim.width();
        double rimLine = rim.top + cfg.rimLineFraction * rim.height();   // where the ring is
        double inner = cfg.innerFraction * rimW / 2;                       // half-width of the "in" zone
        double entrySpeed = cfg.minEntrySpeed * rimW;                      // px/s downward needed to go in

        ShotEvent result = null;
        switch (phase) {
            case IDLE:
                if (ball != null && ball.measured && ball.hits >= (atCentre ? cfg.minTrackHitsAtCentre : cfg.minTrackHits)
                        && ball.y < rim.top - cfg.attemptAboveRim * rimW) {
                    phase = Phase.IN_FLIGHT;
                    attemptTime = t;
                    lastRimContactTime = Double.NaN;
                }
                break;

            case IN_FLIGHT:
                // Is the ball around the rim right now (bouncing/rolling on it, or just off the board)?
                if (ball != null && ball.measured && Math.abs(ball.x - rimCx) <= cfg.belowXFactor * rimW
                        && ball.y >= rim.top - 2 * ball.size && ball.y <= rim.bottom) {
                    lastRimContactTime = t;
                }
                boolean rattling = t - lastRimContactTime < 0.5;    // false while NaN
                if ((t - attemptTime > cfg.shotTimeoutSec && !rattling) || t - attemptTime > cfg.maxShotSec) {
                    result = finish(false, t, "timeout");
                    break;
                }
                // Seen right at the top of the ring, inside it, moving down → it's going in (it may
                // vanish into the net next frame, so don't wait for it to pass the line).
                if (ball != null && ball.measured && ball.vy > entrySpeed && Math.abs(ball.x - rimCx) <= inner
                        && ball.y >= rim.top - ball.size && ball.y <= rimLine + ball.size) {
                    phase = Phase.IN_RIM;
                    inRimTime = t;
                    break;
                }
                if (ball != null && prev != null && prev.y < rimLine && ball.y >= rimLine && ball.vy > entrySpeed) {
                    // The ball crossed the ring's line going down. Where, horizontally?
                    double f = (rimLine - prev.y) / (ball.y - prev.y);
                    double crossX = prev.x + f * (ball.x - prev.x);
                    if (Math.abs(crossX - rimCx) <= inner) {
                        phase = Phase.IN_RIM;
                        inRimTime = t;
                        break;
                    }
                }
                // Seen below the rim without the fast entry. Usually it came down beside the rim (from
                // the side, a ball in front of the rim can look "under" it) → miss. Exception: it was
                // on the rim and dropped in slowly from the middle ("rolled in").
                if (ball != null && ball.measured && ball.y > rim.bottom) {
                    if (!Double.isNaN(lastRimContactTime) && rolledIn(ball, t, rim, rimCx, rimW)) {
                        result = finish(true, t, "rolled in off the rim");
                    } else if (throughNetUnseen(ball, t, rim, rimCx, rimW)) {
                        result = finish(true, t, "dropped out of the net (not seen going in)");
                    } else {
                        result = finish(false, t, "came down without going through the ring");
                    }
                    break;
                }
                // Rolled in and vanished into the net: last seen at ring height in the middle of the
                // rim, moving down, after touching the rim - and not seen since.
                if (cfg.occlusionCountsAsMake && (ball == null || !ball.measured) && lastMeasured != null
                        && !Double.isNaN(lastRimContactTime) && t - lastMeasuredTime >= cfg.occlusionMakeSec
                        && lastMeasured.vy > 0 && lastMeasured.y >= rimLine - 0.5 * lastMeasured.size
                        && Math.abs(lastMeasured.x - rimCx) <= cfg.rollInZone * rimW) {
                    result = finish(true, t, "rolled in, hidden by the net");
                }
                break;

            case IN_RIM:
                if (ball != null && ball.measured) {
                    if (ball.y < rim.top && ball.vy < 0) {
                        phase = Phase.IN_FLIGHT;               // popped back up: rim-out so far
                    } else if (ball.y > rim.bottom) {
                        // Where did it pass the bottom of the rim box? Interpolate between the last
                        // position SEEN above it and this one (frames in between may be missing).
                        double xAtBottom = ball.x;
                        TrackPoint a = lastSeenAboveBottom;
                        if (a != null && ball.y > a.y && t - a.t <= 0.6) {
                            double f = (rim.bottom - a.y) / (ball.y - a.y);
                            xAtBottom = a.x + f * (ball.x - a.x);
                        }
                        boolean made = Math.abs(xAtBottom - rimCx) <= cfg.belowXFactor * rimW;
                        result = finish(made, t, made ? "dropped through the rim" : "rolled off the side");
                    }
                } else if (cfg.occlusionCountsAsMake && t - lastMeasuredTime >= cfg.occlusionMakeSec
                        && lastMeasuredTime >= inRimTime - 0.25) {
                    result = finish(true, t, "disappeared into the net");
                }
                if (result == null && phase == Phase.IN_RIM && t - inRimTime > cfg.candidateTimeoutSec) {
                    boolean inside = lastMeasured != null && lastMeasured.y >= rim.top
                            && Math.abs(lastMeasured.x - rimCx) <= inner;
                    result = finish(inside, t, "decided after waiting at the rim");
                }
                break;

            case COOLDOWN:
                boolean ballDown = ball == null || ball.y > rim.bottom;
                boolean newShot = ball != null && ball.measured && ball.vy < 0
                        && Math.abs(ball.x - rimCx) > cfg.newShotDistance * rimW;
                if ((t - cooldownStart >= cfg.cooldownSec && ballDown) || newShot) {
                    phase = Phase.IDLE;
                }
                break;
        }
        if (ball != null && ball.measured && ball.y <= rim.bottom) lastSeenAboveBottom = ball;
        prev = ball;
        return result;
    }

    /**
     * Did a slow ball drop in from the rim? Its last position above the rim-box bottom must be at
     * ring height in the middle of the rim, and it must cross the box bottom under the middle.
     */
    private boolean rolledIn(TrackPoint below, double t, Detection rim, double rimCx, double rimW) {
        TrackPoint a = lastSeenAboveBottom;
        if (a == null || t - a.t > 0.6 || below.y <= a.y) return false;
        boolean atRingHeight = a.y >= rim.top - 0.5 * a.size;
        boolean wasInMiddle = Math.abs(a.x - rimCx) <= cfg.rollInZone * rimW;
        double f = (rim.bottom - a.y) / (below.y - a.y);
        double xAtBottom = a.x + f * (below.x - a.x);
        boolean droppedUnderMiddle = Math.abs(xAtBottom - rimCx) <= cfg.rollInZone * rimW;
        return atRingHeight && wasInMiddle && droppedUnderMiddle;
    }

    /**
     * Did the ball go through the net without being seen? Last seen above the rim (so nothing was
     * seen between the rim top and bottom), recently, and now first seen just under the net near
     * the middle.
     */
    private boolean throughNetUnseen(TrackPoint below, double t, Detection rim, double rimCx, double rimW) {
        TrackPoint a = lastSeenAboveBottom;
        if (a == null || a.y >= rim.top || t - a.t > cfg.hiddenDropMaxSec) return false;
        boolean underMiddle = Math.abs(below.x - rimCx) <= cfg.netExitZone * rimW;
        boolean justUnderNet = below.y <= rim.bottom + cfg.netExitDepth * rimW;
        return underMiddle && justUnderNet;
    }

    /** Back to the start (e.g. new session). */
    public void reset() {
        phase = Phase.IDLE;
        prev = null;
        lastMeasured = null;
        lastSeenAboveBottom = null;
        lastMeasuredTime = Double.NaN;
        lastRimContactTime = Double.NaN;
    }

    private ShotEvent finish(boolean made, double t, String reason) {
        phase = Phase.COOLDOWN;
        cooldownStart = t;
        return new ShotEvent(made, attemptTime, t, reason);
    }
}
