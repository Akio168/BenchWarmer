package com.benchwarmer.shots;

/**
 * Every threshold the shot detector uses, in one place so they're easy to tune.
 * Sizes are relative to the rim (its width/height in pixels) so they work at any distance
 * from the hoop and any camera resolution.
 */
public final class ShotConfig {

    /** Attempt starts when the ball centre rises this far (× rim width) above the rim's top edge. */
    public double attemptAboveRim = 0.25;

    /**
     * ...and only if the detector has seen this ball in at least this many frames of its track. 1 = OFF
     * (a ball seen in a single frame is enough, as before). 3 would ignore single-frame false balls above
     * the rim. ON (2) since 2026-12-08: side session with 78 attempts, 11 were not shots (a fixed false ball above the rim, dribbling,
     * grabbing the ball); this setting removes 7 of them and loses 1 real shot (a swish that appeared in one frame).
     */
    public int minTrackHits = 2;

    /**
     * The same setting for the CENTRE camera: 1 (off). In the 2026-12-05 centre session the 2-frame check dropped 12 of 102 real shots
     * (the ball is seen only a frame or two above the rim from half court) and removed just 2 false attempts.
     */
    public int minTrackHitsAtCentre = 1;

    /**
     * Sideline / behind cameras: when the trained make/miss model and the rules disagree, the model's verdict counts (p >= 0.5 = make).
     * On the 125 real side shots (both days) the two disagreed 7 times and the model was right 6 (rules 1): 112/125 vs 107/125 right.
     * NOT used at the centre camera: there the rules won the disagreements 19 to 13. The model was trained on simulation only and
     * never saw these shots, but the choice of this strategy was made after looking at them (small sample): re-check on new sessions.
     */
    public boolean modelDecidesOffCentre = true;

    /**
     * WHICH model decides when {@link #modelDecidesOffCentre} is on: true = the one trained on real labelled shots (recorded as "model2"
     * in the session file), false = the older one trained on simulated shots. On the two sessions neither had seen (2026-12-14 and 12-21,
     * model alone) the real-shot model was right on 123 of 132 shots, the app as it then ran on 117. Switched on 2026-12-23.
     * Falls back to the simulation model if there is no real-shot model.
     */
    public boolean realModelDecides = true;

    /**
     * Guard for {@link #modelDecidesOffCentre}: the model may only turn the rules' MISS into a MAKE if the ball was measured within this many
     * rim widths of the ring centre while at ring height (feature min_radial; 10 = never seen there). 0 = guard off.
     * Evidence (2026-12-13, three labelled sideline sessions, 14 model overrules): of the 7 overrules miss -> make, the 3 real makes had
     * min_radial 0.03 / 1.79 / 0.02 and the 4 attempts that were NOT shots (dribbling, grabbing the ball) all had min_radial 10, so the model
     * had inflated the score with 4 fake makes. Make -> miss overrules (7: 6 right) are not restricted.
     */
    public double modelMakeMaxRadial = 2.5;

    /**
     * Rim bounce-outs: at the sideline / behind camera a verdict MAKE whose ball path reversed its vertical direction at least this many times
     * near the rim (feature n_bounces: rattling on the rim) is changed to MISS. 0 = off. Evidence (2026-12-13; 119 rules-MAKE real shots in
     * three sideline sessions, 16 of them really misses): >= 2 reversals flagged 12 shots, 9 fake makes and 3 real makes (>= 3 reversals: 3 and
     * 0). The 2D picture cannot see a ball that hits the front rim and falls out the other side, so this is a statistical signal, not a
     * proof: it costs about 3 real makes per 9 fake makes removed.
     * 2026-12-14: the 12-14 sideline session (82 real shots, never seen when the rule was chosen) showed that 2 does NOT generalise: it turned
     * 7 real makes into misses and removed only 2 fake makes (app 71 -> 66 of 82 right). Right shots over the four labelled sideline sessions
     * (of 256): off 227, 2 reversals 228, 3 reversals 230, 4 reversals 228. 3 is never worse than off in any session; chosen as the conservative
     * value (it was still picked with hindsight: expect about zero net gain, treat the rule as nearly neutral).
     */
    public int rimRattleBounces = 3;

    /**
     * Real-throw check (ThrowCheck) at the sideline / behind camera: an attempt that is not a throw is dropped (not counted, logged as
     * "#dropped" in the recording). On/off here; the thresholds follow. Evidence (2026-12-13, three labelled sideline sessions, 191 matched
     * attempts: 91 makes, 85 misses, 15 NOT shots): see throwStaticV / throwMinPointsForMiss. Centre camera: never applied.
     */
    public boolean throwCheck = true;

    /** Fewest measured ball points (and seconds) before a track counts as judgeable (below that the attempt is always kept). */
    public int throwMinPoints = 4;
    public double throwMinSpan = 0.3;

    /**
     * "The ball did not move": judgeable track whose vertical range is below throwStaticV rim widths AND horizontal range below throwStaticU.
     * Evidence: 5 of the 15 non-shots (held ball / a fixed false detection at the ring) had vertical range 0.02-0.03 and horizontal 0.00-0.09;
     * every moving real throw had vertical range >= 0.24 (91 makes + 85 misses: the next-smallest are 0.07 and 0.24). Two real MISSES
     * (12-05 side) also had a static track (0.03 / 0.07): a fixed false ball was followed while the real flight was not tracked, so those
     * two verdicts were right only by luck. Cost: those 2 of 176 real shots; gain: 5 of 15 non-shots. Thresholds sit in the gap.
     */
    public double throwStaticV = 0.12;
    public double throwStaticU = 0.15;

    /**
     * A verdict MISS (by the rules, before the model) with fewer measured ball points than this in the attempt window is not a throw.
     * Evidence: all 78 real misses that the rules called MISS had at least 5 measured points (median 13, 10th percentile 9); 6 of the 15
     * non-shots had fewer than 4 (they were MISS: timeout / came down); the threshold 4 sits in the gap (non-shots 1,2,3,3,3,3 | 4,4 | real
     * misses 5 and more). Makes are never dropped by this (5 real swishes had fewer than 4 points). 0 = off.
     * <p>
     * Lowered from 4 to 3 on 2026-12-23: in poor light (12-21 session) three real shots were seen in only 3 frames each and were dropped.
     * On all sideline sessions 3 keeps them and lets 4 more non-shots be counted (none as a make).
     */
    public int throwMinPointsForMiss = 3;

    /**
     * An attempt whose ball looks wider than this many rim widths (median of the sightings above the rim around the attempt) is not a
     * shot: the ball is close to the camera (held, dribbled, or something else that is ball-coloured), not at the basket. All cameras.
     * 0 = off. 2026-12-25 (camera set low): real shots about 0.5-1.0, false attempts mostly 1.3-6.4.
     */
    public double maxBallToRimWidth = 1.5;

    /**
     * Camera at half court (CENTER): when the rules cannot see how a shot ended - "timeout" or "decided after waiting at
     * the rim" - count it as a MAKE instead of a miss. OFF by default since 2026-12-08: with the rim crop pass the ball is found
     * much more often, and in the new centre session (50 labelled shots) 8 of 8 verdicts changed by this rule were wrong
     * (36/50 right with it, 44/50 without). Kept as a switch because the 2026-12-05 session (no crop pass) favoured it.
     * Original reasoning: From half court the ball is tiny and the shooter hides it, and a swish
     * simply vanishes in the net. Real session 2026-12-05 (centre, 101 labelled shots): these two verdicts were right 7 of
     * 32 times as "miss"; as "make" they would have been right 25 of 32. Does NOT apply to other camera positions
     * (side view: only 3 such shots, none a real make).
     */
    public boolean lostBallNearRimIsMakeAtCentre = false;

    /**
     * Where the actual ring is inside the "rim" box, as a fraction of the box height from its top.
     * Our training labels box the ring AND the net, so the ring is near the top (real videos:
     * a 44×39 px box with the ring in its top quarter). For a thin ring-only box this is still fine.
     */
    public double rimLineFraction = 0.25;

    /**
     * A make must enter the ring (its line, see rimLineFraction) inside the central part of the rim:
     * |x - rim centre| ≤ innerFraction × rimWidth / 2. (1.0 = anywhere between the rim edges.)
     */
    public double innerFraction = 0.8;

    /**
     * Entering the ring needs a clear downward speed, in rim widths per second. A ball rolling
     * slowly across the top of the rim (e.g. after the backboard) is not "going in" yet.
     */
    public double minEntrySpeed = 3.0;

    /**
     * After a result, a ball seen RISING this many rim widths away from the rim is a new shot,
     * even if the cooldown isn't over (quick follow-up shots).
     */
    public double newShotDistance = 2.0;

    /**
     * "Under the rim" = the ball crosses the bottom of the rim box within this × rim width of the
     * rim centre, horizontally (judged between the last position seen above the box bottom and
     * the first one seen below it, so missed frames don't matter).
     */
    public double belowXFactor = 0.75;

    /** No result this long after the attempt started → miss (extended while the ball rattles on the rim). */
    public double shotTimeoutSec = 2.5;

    /** Hard limit for one shot, even while the ball keeps rattling on the rim. */
    public double maxShotSec = 4.0;

    /**
     * "Rolled in" (rim-bounce or bank shot that drops in slowly): the ball's last position above the
     * rim-box bottom, and where it crossed that bottom, must both be within this × rim width of the
     * rim centre (i.e. the middle 60% of the rim). A ball rolling off the front/back edge is further out.
     */
    public double rollInZone = 0.3;

    /**
     * "Through the net, unseen" (rim near the top of the picture, ball out of view above it, then
     * hidden by the net): the ball must have been last seen above the rim at most this long ago...
     */
    public double hiddenDropMaxSec = 1.5;
    /** ...and be first seen again within this × rim width of the rim centre, horizontally... */
    public double netExitZone = 0.5;
    /** ...and no more than this × rim width below the rim box (i.e. just coming out of the net). */
    public double netExitDepth = 1.0;

    /**
     * After the ball goes down into the rim, if it disappears (hidden by the net) for this long
     * without coming back out above or beside the rim, count it as a make.
     */
    public double occlusionMakeSec = 0.5;
    public boolean occlusionCountsAsMake = true;

    /** Longest wait after the ball enters the rim before deciding. */
    public double candidateTimeoutSec = 1.0;

    /** After a result, wait at least this long (and for the ball to drop below the rim) before the next attempt. */
    public double cooldownSec = 0.8;
}
