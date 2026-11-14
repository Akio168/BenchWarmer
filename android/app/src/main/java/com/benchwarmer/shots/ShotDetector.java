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
 *                                         ▼                                         or vanishes into the net
 *                                       MISS ◀──── ball pops back up / rolls out ───────────  MAKE
 *   After MISS/MAKE: COOLDOWN (wait for the ball to come back down) → IDLE.
 *
 * Image coordinates: y grows DOWNWARD, so "above the rim" means a SMALLER y.
 * Plain Java (no Android) → tested with simulated ball paths in ShotDetectorTest.
 */
public final class ShotDetector {

    public enum Phase { IDLE, IN_FLIGHT, IN_RIM, COOLDOWN }

    private final ShotConfig cfg;
    private Phase phase = Phase.IDLE;
    private TrackPoint prev;              // previous tracked point (measured or predicted)
    private double attemptTime, inRimTime, cooldownStart;
    private double lastMeasuredTime = Double.NaN;
    private TrackPoint lastMeasured;
    private TrackPoint lastSeenAboveBottom; // last measured point not yet below the rim box bottom

    public ShotDetector() {
        this(new ShotConfig());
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
                if (ball != null && ball.measured && ball.y < rim.top - cfg.attemptAboveRim * rimW) {
                    phase = Phase.IN_FLIGHT;
                    attemptTime = t;
                }
                break;

            case IN_FLIGHT:
                if (t - attemptTime > cfg.shotTimeoutSec) {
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
                // A make has to go through the ring (IN_RIM). If the ball is SEEN below the rim
                // without having entered it, it came down beside it - in front, behind, or off the
                // backboard. (From the side, a ball in front of the rim can look "under" it.)
                if (ball != null && ball.measured && ball.y > rim.bottom) {
                    result = finish(false, t, "came down without going through the ring");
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

    /** Back to the start (e.g. new session). */
    public void reset() {
        phase = Phase.IDLE;
        prev = null;
        lastMeasured = null;
        lastSeenAboveBottom = null;
        lastMeasuredTime = Double.NaN;
    }

    private ShotEvent finish(boolean made, double t, String reason) {
        phase = Phase.COOLDOWN;
        cooldownStart = t;
        return new ShotEvent(made, attemptTime, t, reason);
    }
}
