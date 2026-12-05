# Dribble Trainer, Step 1 (Dribble Counter) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A second app mode: the phone stands in front of the player; the front camera counts dribbles in a timed round and shows a live/dead light, a count, a timer and dribbles per second.

**Architecture:** Plain-Java logic (`DribbleCounter` finds bounces from the ball's vertical path, `DribbleRound` runs the 3-2-1 countdown and the 30/60 s round) tested without a phone. An Android `DribblePipeline` runs the existing v1 ball detector on front-camera frames and feeds the logic; `DribbleActivity` + `DribbleOverlayView` show it; a new `LaunchActivity` start screen chooses between the shot tracker and the dribble trainer.

**Tech Stack:** Java only, CameraX (existing), LiteRT `YoloDetector` (existing), JUnit 4. No new dependencies.

**Spec:** `docs/superpowers/specs/2026-12-06-dribble-trainer-design.md`

## Global Constraints

- App code is **Java only** (no Kotlin in `src/`). minSdk 26. No new dependencies or permissions (front camera uses the existing CAMERA permission).
- 100 % on-device inference. Inference runs on the camera analysis thread, never on the UI thread.
- CV / game logic goes into plain Java classes with **no Android imports** (package `com.benchwarmer.dribble`), so JUnit can test them.
- The developer is learning Java and Android: explain non-obvious Java / Android concepts in short comments.
- The shot tracker must keep working unchanged: all existing tests (186 at the start of this plan) must still pass after every task, and `adb shell am start -n com.benchwarmer/.MainActivity` must still open the shot screen.
- Build and test from `android/` with `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr'` and `./gradlew.bat` (Git Bash). Run from `android/`, otherwise nothing runs.
- Commit messages end with the line `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`. Commit and push finished, verified work to `main`.
- Spec deviation (improvement found while planning): **rate = (n - 1) / (last bounce - first bounce)** over the bounces of the last 3 s (n >= 2), not n / (time since first). The spec's formula over-estimates (3 bounces 0.4 s apart would read 3.75/s instead of 2.5/s). Task 8 updates the spec line.

## File Structure

| file | responsibility |
|---|---|
| `android/app/src/main/java/com/benchwarmer/dribble/DribbleCounter.java` (new) | ball path -> bounces, live flag, rate. Plain Java. |
| `android/app/src/main/java/com/benchwarmer/dribble/DribbleRound.java` (new) | READY / COUNTDOWN / RUNNING / DONE state machine and the round's count. Plain Java. |
| `android/app/src/main/java/com/benchwarmer/shots/DetectionLog.java` (modify) | new `bounce(t)` line `#bounce,<t>` for the recorder. |
| `android/app/src/main/java/com/benchwarmer/camera/CameraSession.java` (modify) | `start(...)` overload that can bind the front camera. |
| `android/app/src/main/java/com/benchwarmer/ml/DribblePipeline.java` (new) | detector + counter + round + recorder for one front-camera frame. |
| `android/app/src/main/java/com/benchwarmer/ui/DribbleOverlayView.java` (new) | draws count, timer, rate, live light, ball marker (mirrored). |
| `android/app/src/main/java/com/benchwarmer/DribbleActivity.java` (new) + `res/layout/activity_dribble.xml` (new) | the dribble screen. |
| `android/app/src/main/java/com/benchwarmer/LaunchActivity.java` (new) + `res/layout/activity_launch.xml` (new) | the start screen with two big buttons. |
| `android/app/src/main/AndroidManifest.xml` (modify) | LAUNCHER moves to `LaunchActivity`; `DribbleActivity` registered. |
| `android/app/src/test/java/com/benchwarmer/dribble/DribbleCounterTest.java`, `DribbleRoundTest.java` (new) | simulated dribbles and round logic. |
| `android/app/src/test/java/com/benchwarmer/shots/DetectionLogBounceTest.java` (new) | the `#bounce` line. |
| `android/app/src/test/java/com/benchwarmer/dribble/DribbleReplayReportTest.java` (new) | replays recorded dribble sessions through the counter (report only, skipped without files). |

---

### Task 1: DribbleCounter (bounce detection)

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/dribble/DribbleCounter.java`
- Test: `android/app/src/test/java/com/benchwarmer/dribble/DribbleCounterTest.java`

**Interfaces:**
- Consumes: `com.benchwarmer.ml.Detection` (`left, top, right, bottom, score` floats; `width()`, `height()`).
- Produces (used by Tasks 4, 7):
  - `public DribbleCounter()` and `public DribbleCounter(DribbleCounter.Config cfg)`
  - `public double update(double t, java.util.List<Detection> balls)` returns the TIME of a bounce confirmed by this frame, or `Double.NaN`
  - `public int count()`, `public double lastBounceTime()` (`Double.NEGATIVE_INFINITY` before the first), `public boolean isLive(double t)`, `public double ratePerSecond(double t)`, `public void reset()`

- [ ] **Step 1: Write the failing tests**

Create `android/app/src/test/java/com/benchwarmer/dribble/DribbleCounterTest.java`:

```java
package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class DribbleCounterTest {

    private static final double SIZE = 60;          // ball width in pixels (close to the camera)
    private static final double FLOOR_Y = 700;      // picture y of the ball centre when it touches the floor (y grows downwards)
    private static final double AMP = 250;          // how high the ball rises above the floor point, in pixels

    private static Detection ballAt(double x, double y, float score) {
        return new Detection(0, "ball", score, (float) (x - SIZE / 2), (float) (y - SIZE / 2),
                (float) (x + SIZE / 2), (float) (y + SIZE / 2));
    }

    /** y of a ball dribbled f times per second: touches the floor at t = k / f. */
    private static double dribbleY(double f, double t) {
        return FLOOR_Y - AMP * Math.abs(Math.sin(Math.PI * f * t));
    }

    /** Feeds a simulated dribble to a new counter: some detections dropped, a little jitter, optionally a second ball lying still. */
    private static DribbleCounter run(double f, double fps, double dropout, double jitter, double seconds, long seed, boolean secondBall) {
        Random r = new Random(seed);
        DribbleCounter c = new DribbleCounter();
        for (double t = 0; t < seconds; t += 1.0 / fps) {
            List<Detection> balls = new ArrayList<>();
            if (r.nextDouble() >= dropout) {
                balls.add(ballAt(300 + jitter * r.nextGaussian(), dribbleY(f, t) + jitter * r.nextGaussian(), 0.8f));
            }
            if (secondBall) balls.add(ballAt(100, FLOOR_Y, 0.5f));
            c.update(t, balls);
        }
        return c;
    }

    /** The spec's accuracy: within 1 bounce per 10 bounces. */
    private static void assertCountClose(String what, double expected, int actual) {
        double tolerance = Math.ceil(expected / 10.0);
        assertTrue(what + ": expected " + expected + " +-" + tolerance + " but counted " + actual, Math.abs(actual - expected) <= tolerance);
    }

    @Test
    public void steadyDribble_countsEveryBounce_atDifferentSpeedsAndFrameRates() {
        for (double f : new double[]{1.5, 2.5, 3.5, 4.0}) {
            for (double fps : new double[]{10, 15}) {
                if (f >= 4.0 && fps < 15) continue;          // 10 FPS gives only 2.5 frames per bounce at 4 per second: a known limit
                for (long seed = 1; seed <= 3; seed++) {
                    DribbleCounter c = run(f, fps, 0.0, 4.0, 10, seed, false);
                    assertCountClose("f=" + f + " fps=" + fps, Math.floor(10 * f), c.count());
                }
            }
        }
    }

    @Test
    public void dribbleWithThirtyPercentOfDetectionsMissing_stillCloseToTheTruth() {
        for (double fps : new double[]{10, 15}) {
            for (long seed = 1; seed <= 5; seed++) {
                DribbleCounter c = run(2.5, fps, 0.3, 4.0, 10, seed, false);
                assertCountClose("fps=" + fps + " seed=" + seed, 25, c.count());
            }
        }
    }

    @Test
    public void ballHeldStill_withOnlyJitter_countsNothing() {
        Random r = new Random(3);
        DribbleCounter c = new DribbleCounter();
        for (double t = 0; t < 5; t += 1 / 15.0) {
            c.update(t, List.of(ballAt(300 + 4 * r.nextGaussian(), 600 + 4 * r.nextGaussian(), 0.8f)));
        }
        assertEquals(0, c.count());
    }

    @Test
    public void secondBallLyingStill_doesNotDisturbTheCount() {
        DribbleCounter c = run(2.5, 15, 0.0, 4.0, 10, 2, true);
        assertCountClose("second ball", 25, c.count());
    }

    @Test
    public void ballMissingForOneSecond_doesNotCreateAPhantomBounce() {
        DribbleCounter c = new DribbleCounter();
        for (double t = 0; t < 8; t += 1 / 15.0) {
            if (t >= 3.0 && t < 4.0) continue;                    // the ball is out of sight (hidden by the hands, blurred)
            c.update(t, List.of(ballAt(300, dribbleY(2.5, t), 0.8f)));
        }
        // 20 real bounces in 8 s, about 2-3 of them happened while the ball was unseen
        assertTrue("counted " + c.count(), c.count() >= 15 && c.count() <= 20);
    }

    @Test
    public void liveLight_isOnWhileDribbling_andOffAboutAMomentAfterTheBallIsDropped() {
        DribbleCounter c = new DribbleCounter();
        double fps = 15;
        for (double t = 0; t < 6; t += 1 / fps) {
            c.update(t, List.of(ballAt(300, dribbleY(2.5, t), 0.8f)));
            if (t > 2.0) assertTrue("live at t=" + t, c.isLive(t));
        }
        int countAtDrop = c.count();
        double lastBounce = c.lastBounceTime();
        for (double t = 6; t < 9; t += 1 / fps) {                       // the ball is dropped and rolls away along the floor
            c.update(t, List.of(ballAt(300 + (t - 6) * 200, FLOOR_Y, 0.8f)));
        }
        assertTrue(c.isLive(lastBounce + 0.1));
        assertFalse(c.isLive(lastBounce + 1.25));
        assertTrue("count grew by " + (c.count() - countAtDrop), c.count() - countAtDrop <= 1);
    }

    @Test
    public void rate_isCloseToTheTrueRate() {
        DribbleCounter c = run(2.5, 15, 0.0, 2.0, 10, 4, false);
        double rate = c.ratePerSecond(10.0);
        assertEquals(2.5, rate, 0.4);
    }

    @Test
    public void rate_isZeroWithoutDribbling() {
        assertEquals(0.0, new DribbleCounter().ratePerSecond(5.0), 1e-9);
    }

    @Test
    public void reset_clearsEverything() {
        DribbleCounter c = run(2.5, 15, 0.0, 2.0, 5, 1, false);
        assertTrue(c.count() > 0);
        c.reset();
        assertEquals(0, c.count());
        assertFalse(c.isLive(5.0));
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run (from `android/`): `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat testDebugUnitTest --tests '*DribbleCounterTest' -q`
Expected: FAIL to compile ("cannot find symbol DribbleCounter").

- [ ] **Step 3: Write the implementation**

Create `android/app/src/main/java/com/benchwarmer/dribble/DribbleCounter.java`:

```java
package com.benchwarmer.dribble;

import com.benchwarmer.ml.Detection;

import java.util.ArrayList;
import java.util.List;

/**
 * Counts dribbles from the vertical path of the ball.
 *
 * In the picture, y grows DOWNWARDS. A dribble bounce is the lowest point of the ball's path (the largest y): the ball falls, touches the floor,
 * then rises. We follow the path with a "zigzag" filter: it only switches between FALLING and RISING when the ball has moved by a clear amount
 * (a fraction of its own width), so jitter in the detector's boxes does not create bounces.
 *
 * A bounce is confirmed a few frames AFTER it happened (when the ball has risen by {@link Config#riseMinBalls}); the returned time is the time
 * of the lowest sample. Frames where the ball was not detected are fine, but a bounce whose lowest point lies in a data gap longer than
 * {@link Config#maxGapAroundSec} is ignored (we cannot tell what happened).
 *
 * Plain Java, no Android imports: tested in DribbleCounterTest with simulated dribbles. Not thread-safe (use it from the camera analysis thread).
 */
public final class DribbleCounter {

    public static final class Config {
        public double fallMinBalls = 0.6;        // the ball must fall this far (in ball widths) before a bounce counts
        public double riseMinBalls = 0.3;        // ... and rise this far after it (this confirms the bounce)
        public double minBounceGapSec = 0.18;    // at most about 5.5 bounces per second
        public double maxGapAroundSec = 0.5;     // data gap around the lowest point beyond which the bounce is ignored
        public double followGateBalls = 3.0;     // the ball we follow moves less than this many ball widths between two frames
        public double recentSec = 0.3;           // for this long after the last sighting we do not jump to a far-away ball
        public double resetAfterSec = 1.5;       // no ball for this long: forget the path
        public double liveStartSec = 0.8;        // "live" window after a single bounce
        public double liveMinSec = 0.5, liveMaxSec = 1.2, liveFactor = 2.2;   // live window = clamp(factor x typical interval)
        public double rateWindowSec = 3.0;
    }

    private enum Mode { UNKNOWN, DOWN, UP }

    private final Config cfg;
    private Mode mode = Mode.UNKNOWN;
    private double lo = Double.NaN, hi = Double.NaN;                 // UNKNOWN: the range of y seen so far
    private double extY, extT, extPrevT = Double.NaN, afterExtT = Double.NaN;   // the current extreme point of the path
    private boolean hasLast;
    private double lastX, lastY, lastSize, lastT = Double.NEGATIVE_INFINITY, prevSampleT = Double.NaN;
    private int count;
    private final List<Double> bounceTimes = new ArrayList<>();

    public DribbleCounter() {
        this(new Config());
    }

    public DribbleCounter(Config cfg) {
        this.cfg = cfg;
    }

    /**
     * @param t     frame time in seconds
     * @param balls the ball detections of this frame (may be empty); other classes must be filtered out by the caller
     * @return the time of a bounce confirmed by this frame, or NaN
     */
    public double update(double t, List<Detection> balls) {
        if (hasLast && t - lastT > cfg.resetAfterSec) resetTracking();
        Detection b = choose(t, balls);
        if (b == null) return Double.NaN;

        double x = (b.left + b.right) / 2.0, y = (b.top + b.bottom) / 2.0, s = (b.width() + b.height()) / 2.0;
        double fall = cfg.fallMinBalls * s, rise = cfg.riseMinBalls * s;
        double result = Double.NaN;

        switch (mode) {
            case UNKNOWN:
                if (Double.isNaN(lo)) {
                    lo = y;
                    hi = y;
                }
                lo = Math.min(lo, y);
                hi = Math.max(hi, y);
                if (y - lo >= fall) {                                  // it has gone down since its highest point: it is falling
                    mode = Mode.DOWN;
                    setExtreme(y, t);
                } else if (hi - y >= fall) {                           // it has gone up since its lowest point: it is rising
                    mode = Mode.UP;
                    setExtreme(y, t);
                }
                break;
            case DOWN:
                if (y >= extY) {                                       // still falling: a new lowest point
                    setExtreme(y, t);
                } else {
                    if (Double.isNaN(afterExtT)) afterExtT = t;
                    if (extY - y >= rise) {                            // risen enough: the lowest point was a bounce
                        double previous = bounceTimes.isEmpty() ? Double.NEGATIVE_INFINITY : bounceTimes.get(bounceTimes.size() - 1);
                        boolean gapsOk = (Double.isNaN(extPrevT) || extT - extPrevT <= cfg.maxGapAroundSec)
                                && afterExtT - extT <= cfg.maxGapAroundSec;
                        if (gapsOk && extT - previous >= cfg.minBounceGapSec) {
                            bounceTimes.add(extT);
                            count++;
                            result = extT;
                        }
                        mode = Mode.UP;
                        setExtreme(y, t);
                    }
                }
                break;
            case UP:
                if (y <= extY) {                                       // still rising: a new highest point
                    setExtreme(y, t);
                } else if (y - extY >= fall) {                         // fallen enough from the top: falling again
                    mode = Mode.DOWN;
                    setExtreme(y, t);
                }
                break;
        }
        hasLast = true;
        lastX = x;
        lastY = y;
        lastSize = s;
        lastT = t;
        prevSampleT = t;
        return result;
    }

    private void setExtreme(double y, double t) {
        extY = y;
        extT = t;
        extPrevT = prevSampleT;
        afterExtT = Double.NaN;
    }

    /** The ball to follow: the one nearest to where it was a moment ago; right after a gap, the most confident one. */
    private Detection choose(double t, List<Detection> balls) {
        Detection best = null;
        if (hasLast) {
            double bestDist = cfg.followGateBalls * lastSize;
            for (Detection d : balls) {
                double dist = Math.hypot((d.left + d.right) / 2.0 - lastX, (d.top + d.bottom) / 2.0 - lastY);
                if (dist <= bestDist) {
                    bestDist = dist;
                    best = d;
                }
            }
            if (best != null || t - lastT <= cfg.recentSec) return best;      // just seen: ignore far-away balls (a second ball, a false ball)
        }
        for (Detection d : balls) if (best == null || d.score > best.score) best = d;
        return best;
    }

    private void resetTracking() {
        mode = Mode.UNKNOWN;
        lo = Double.NaN;
        hi = Double.NaN;
        hasLast = false;
        prevSampleT = Double.NaN;
        extPrevT = Double.NaN;
        afterExtT = Double.NaN;
    }

    /** Forgets everything, including the count (start of a new round). */
    public void reset() {
        resetTracking();
        count = 0;
        bounceTimes.clear();
        lastT = Double.NEGATIVE_INFINITY;
    }

    public int count() {
        return count;
    }

    public double lastBounceTime() {
        return bounceTimes.isEmpty() ? Double.NEGATIVE_INFINITY : bounceTimes.get(bounceTimes.size() - 1);
    }

    /** True while the dribble is alive: the last bounce is younger than about 2.2 typical bounce intervals (0.5-1.2 s). */
    public boolean isLive(double t) {
        int n = bounceTimes.size();
        if (n == 0) return false;
        double window = cfg.liveStartSec;
        if (n >= 2) {
            List<Double> intervals = new ArrayList<>();
            for (int i = Math.max(1, n - 3); i < n; i++) intervals.add(bounceTimes.get(i) - bounceTimes.get(i - 1));
            java.util.Collections.sort(intervals);
            double median = intervals.get(intervals.size() / 2);
            window = Math.max(cfg.liveMinSec, Math.min(cfg.liveMaxSec, cfg.liveFactor * median));
        }
        return t - bounceTimes.get(n - 1) <= window;
    }

    /** Dribbles per second over the last few seconds: (bounces - 1) / time between the first and the last of them. 0 if fewer than two. */
    public double ratePerSecond(double t) {
        int first = -1, last = -1;
        for (int i = 0; i < bounceTimes.size(); i++) {
            double bt = bounceTimes.get(i);
            if (bt > t - cfg.rateWindowSec && bt <= t) {
                if (first < 0) first = i;
                last = i;
            }
        }
        if (first < 0 || last == first) return 0;
        return (last - first) / (bounceTimes.get(last) - bounceTimes.get(first));
    }
}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat testDebugUnitTest --tests '*DribbleCounterTest' -q`
Expected: PASS (all 9 tests). If a test fails, read its message: `steadyDribble...` prints the counted number. A failure at `f=4.0` means the thresholds are too strict for 3.75 frames per bounce: lower `fallMinBalls` to 0.5 (and say so in the commit message). Do NOT loosen the assertion's tolerance.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/dribble/DribbleCounter.java android/app/src/test/java/com/benchwarmer/dribble/DribbleCounterTest.java
git commit -m "Dribble counter: bounces from the ball's vertical path, live flag, rate (plain Java, simulated tests)

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

---

### Task 2: DribbleRound (countdown and timed round)

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/dribble/DribbleRound.java`
- Test: `android/app/src/test/java/com/benchwarmer/dribble/DribbleRoundTest.java`

**Interfaces:**
- Consumes: nothing (times are seconds as `double`).
- Produces (used by Task 4):
  - `public enum State { READY, COUNTDOWN, RUNNING, DONE }`, `public static final double COUNTDOWN_SEC = 3.0`
  - `public void start(double nowSec, int seconds)` (from READY or DONE), `public State update(double nowSec)`, `public void onBounce(double bounceTimeSec)`, `public int count()`, `public State state()`, `public double secondsLeft(double nowSec)`, `public double averagePerSecond()`, `public void reset()`

- [ ] **Step 1: Write the failing tests**

Create `android/app/src/test/java/com/benchwarmer/dribble/DribbleRoundTest.java`:

```java
package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DribbleRoundTest {

    @Test
    public void startsReady_thenCountdown_thenRunning_thenDone() {
        DribbleRound r = new DribbleRound();
        assertEquals(DribbleRound.State.READY, r.state());
        r.start(100.0, 30);
        assertEquals(DribbleRound.State.COUNTDOWN, r.update(100.5));
        assertEquals(DribbleRound.State.RUNNING, r.update(103.2));
        assertEquals(DribbleRound.State.RUNNING, r.update(132.9));
        assertEquals(DribbleRound.State.DONE, r.update(133.1));
    }

    @Test
    public void countsOnlyBouncesInsideTheRunningPart() {
        DribbleRound r = new DribbleRound();
        r.start(10.0, 30);
        r.update(11.0);
        r.onBounce(11.0);                       // during the countdown: not counted
        r.update(13.5);
        r.onBounce(13.2);                       // running: counted
        r.onBounce(20.0);
        r.update(43.5);
        r.onBounce(43.2);                       // after the end (13.0 + 30): not counted
        assertEquals(2, r.count());
    }

    @Test
    public void secondsLeft_showsTheCountdownThenTheRemainingTime() {
        DribbleRound r = new DribbleRound();
        r.start(0.0, 30);
        r.update(0.2);
        assertEquals(3.0, r.secondsLeft(0.2), 0.0);          // countdown shows 3, 2, 1 (rounded up)
        r.update(2.5);
        assertEquals(1.0, r.secondsLeft(2.5), 0.0);
        r.update(10.0);
        assertEquals(23.0, r.secondsLeft(10.0), 0.0);        // 3 + 30 - 10 = 23 s left in the round
    }

    @Test
    public void averagePerSecond_isCountOverTheRoundLength() {
        DribbleRound r = new DribbleRound();
        r.start(0.0, 30);
        r.update(3.5);
        for (int i = 0; i < 100; i++) r.onBounce(3.0 + i * 0.4);  // 100 bounces 0.4 s apart: only those before 33.0 (the round's end) count
        r.update(34.0);
        assertEquals(DribbleRound.State.DONE, r.state());
        assertEquals(75, r.count());                              // i = 0..74 gives times 3.0 .. 32.6
        assertEquals(2.5, r.averagePerSecond(), 1e-9);
    }

    @Test
    public void resetGoesBackToReady_andARoundCanBeStartedAgain() {
        DribbleRound r = new DribbleRound();
        r.start(0.0, 30);
        r.update(5.0);
        r.onBounce(4.0);
        r.reset();
        assertEquals(DribbleRound.State.READY, r.state());
        assertEquals(0, r.count());
        r.start(50.0, 60);
        assertEquals(DribbleRound.State.COUNTDOWN, r.update(50.1));
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat testDebugUnitTest --tests '*DribbleRoundTest' -q`
Expected: FAIL to compile ("cannot find symbol DribbleRound").

- [ ] **Step 3: Write the implementation**

Create `android/app/src/main/java/com/benchwarmer/dribble/DribbleRound.java`:

```java
package com.benchwarmer.dribble;

/**
 * One timed dribble round: READY (waiting for Start) -> COUNTDOWN (3 s: 3, 2, 1) -> RUNNING (30 or 60 s) -> DONE.
 * Only bounces whose time falls inside the RUNNING part count. Plain Java, tested in DribbleRoundTest.
 */
public final class DribbleRound {

    public enum State { READY, COUNTDOWN, RUNNING, DONE }

    public static final double COUNTDOWN_SEC = 3.0;

    private State state = State.READY;
    private double runStart, runEnd;
    private int seconds;
    private int count;

    /** Begins the countdown. Works from READY and from DONE (a new round). */
    public void start(double nowSec, int seconds) {
        this.seconds = seconds;
        this.runStart = nowSec + COUNTDOWN_SEC;
        this.runEnd = runStart + seconds;
        this.count = 0;
        this.state = State.COUNTDOWN;
    }

    /** Moves the state forward with the clock; call it for every frame. */
    public State update(double nowSec) {
        if (state == State.COUNTDOWN && nowSec >= runStart) state = State.RUNNING;
        if (state == State.RUNNING && nowSec >= runEnd) state = State.DONE;
        return state;
    }

    /** A bounce that happened at {@code bounceTimeSec} (the counter confirms bounces a little late, so the time can be slightly in the past). */
    public void onBounce(double bounceTimeSec) {
        if ((state == State.RUNNING || state == State.DONE) && bounceTimeSec >= runStart && bounceTimeSec < runEnd) count++;
    }

    public int count() {
        return count;
    }

    public State state() {
        return state;
    }

    /** COUNTDOWN: 3, 2, 1 (rounded up). RUNNING: whole seconds left, including the 3 s countdown offset only before the run starts. */
    public double secondsLeft(double nowSec) {
        if (state == State.COUNTDOWN) return Math.ceil(runStart - nowSec);
        if (state == State.RUNNING) return Math.ceil(runEnd - nowSec) + 0.0;
        return 0;
    }

    /** Average dribbles per second over the whole round (meaningful when DONE). */
    public double averagePerSecond() {
        return seconds == 0 ? 0 : count / (double) seconds;
    }

    public void reset() {
        state = State.READY;
        count = 0;
    }
}
```

NOTE for the implementer: the third test expects `secondsLeft(10.0)` to be 23.0 while RUNNING with `runStart = 3`, `runEnd = 33` (start at 0.0, 30 s): `ceil(33 - 10) = 23`. That matches the code above; the test comment ("3 + 30 - 10") describes the same number. Do not add the countdown offset again.

- [ ] **Step 4: Run to verify it passes**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat testDebugUnitTest --tests '*DribbleRoundTest' -q`
Expected: PASS (5 tests).

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/dribble/DribbleRound.java android/app/src/test/java/com/benchwarmer/dribble/DribbleRoundTest.java
git commit -m "Dribble round: countdown, timed run, count (plain Java)

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

---

### Task 3: Recorder line `#bounce`, and front camera in CameraSession

**Files:**
- Modify: `android/app/src/main/java/com/benchwarmer/shots/DetectionLog.java` (add one method after `note(...)`)
- Modify: `android/app/src/main/java/com/benchwarmer/camera/CameraSession.java:55-57` and `:94`
- Test: `android/app/src/test/java/com/benchwarmer/shots/DetectionLogBounceTest.java`

**Interfaces:**
- Consumes: existing `DetectionLog(Writer out, int width, int height, String model, String camera)`.
- Produces (used by Tasks 4, 5):
  - `DetectionLog.bounce(double t) throws IOException` writes `#bounce,<t with 3 decimals>` and a newline
  - `CameraSession.start(LifecycleOwner owner, PreviewView previewView, ImageAnalysis.Analyzer analyzer, boolean useFrontCamera)`; the old 3-argument `start` keeps working (back camera)

- [ ] **Step 1: Write the failing test**

Create `android/app/src/test/java/com/benchwarmer/shots/DetectionLogBounceTest.java`:

```java
package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.StringWriter;

public class DetectionLogBounceTest {

    @Test
    public void bounceIsWrittenAsACommentLine_andTheHeaderSaysFront() throws IOException {
        StringWriter sw = new StringWriter();
        DetectionLog log = new DetectionLog(sw, 640, 480, "m.tflite", "front");
        log.bounce(12.3456);
        log.bounce(13.0);
        log.close();
        String[] lines = sw.toString().split("\n");
        assertEquals("#source=phone,width=640,height=480,model=m.tflite,camera=front", lines[0]);
        assertTrue(sw.toString().contains("#bounce,12.346\n"));
        assertTrue(sw.toString().contains("#bounce,13.000\n"));
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat testDebugUnitTest --tests '*DetectionLogBounceTest' -q`
Expected: FAIL to compile ("cannot find symbol bounce").

- [ ] **Step 3: Implement**

In `DetectionLog.java`, add this method directly after the `note(String text)` method (use the Edit tool; match `public void shotPosition(` and insert before its Javadoc comment). The newline in the string literal must be typed as backslash-n inside the Java source:

```java
    /** Records that the dribble counter confirmed a bounce at time {@code t} (seconds): lets a dribble session be replayed and compared. */
    public void bounce(double t) throws IOException {
        out.write(String.format(Locale.US, "#bounce,%.3f\n", t));
    }
```

In `CameraSession.java`, replace the line `public void start(LifecycleOwner owner, PreviewView previewView, ImageAnalysis.Analyzer analyzer) {` with:

```java
    public void start(LifecycleOwner owner, PreviewView previewView, ImageAnalysis.Analyzer analyzer) {
        start(owner, previewView, analyzer, false);
    }

    /**
     * Same as above, but {@code useFrontCamera} chooses the selfie camera (the dribble trainer). CameraX mirrors the PREVIEW of the front
     * camera (like a mirror) but NOT the frames given to the analyzer: code that draws on top of the preview has to flip x itself.
     */
    public void start(LifecycleOwner owner, PreviewView previewView, ImageAnalysis.Analyzer analyzer, boolean useFrontCamera) {
```

and replace `provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis);` with:

```java
                provider.bindToLifecycle(owner, useFrontCamera ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA,
                        preview, analysis);
```

- [ ] **Step 4: Run all tests and build**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat assembleDebug testDebugUnitTest -q`
Expected: build succeeds, all tests pass (the 186 existing + the new ones from Tasks 1-3).

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/shots/DetectionLog.java android/app/src/main/java/com/benchwarmer/camera/CameraSession.java android/app/src/test/java/com/benchwarmer/shots/DetectionLogBounceTest.java
git commit -m "Recorder: #bounce line; CameraSession can bind the front camera

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

---

### Task 4: DribblePipeline (detector + counter + round + recorder)

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/ml/DribblePipeline.java`

**Interfaces:**
- Consumes: `YoloDetector.create(Context, String asset, int inputSize, YoloDetector.Backend)` and `detect(Bitmap frame, int rotation, String[] labels, float scoreThreshold, float iouThreshold)`; `ModelInfo.labelsForFileName(String)`, `ModelInfo.inputSizeFromFileName(String)`; `FrameConverter.uprightWidth/Height(int w, int h, int rotation)`; `DribbleCounter` (Task 1), `DribbleRound` (Task 2), `DetectionLog` incl. `bounce(double)` (Task 3).
- Produces (used by Tasks 5, 6):
  - `public DribblePipeline(Context context)`
  - `public FrameResult process(Bitmap frame, int rotation, long timestampMs, double fps)` (analysis thread)
  - `public void startRound(int seconds)`, `public void stopRound()` (UI thread; take effect on the next frame)
  - `public void close()` (analysis thread)
  - `public static final class FrameResult` with public final fields: `int frameWidth, frameHeight; double ballX, ballY, ballSize` (upright picture pixels; `Double.NaN` when no ball was found this frame); `int count; boolean live; double rate; DribbleRound.State state; double secondsLeft; double averagePerSecond; String hud`

This class needs a phone to run (LiteRT, Bitmap), so it has no unit test; the logic it calls is tested in Tasks 1-3. It is verified by the build here and on the phone in Task 8.

- [ ] **Step 1: Create the class**

Create `android/app/src/main/java/com/benchwarmer/ml/DribblePipeline.java`:

```java
package com.benchwarmer.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.dribble.DribbleCounter;
import com.benchwarmer.dribble.DribbleRound;
import com.benchwarmer.shots.DetectionLog;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Everything the dribble screen needs for ONE front-camera frame: the ball detector (the same v1 ball/rim model the shot tracker uses; the rim
 * is ignored), the {@link DribbleCounter}, the {@link DribbleRound} and a recording of the session (for replaying and checking it on the PC).
 *
 * Threading: {@link #process} and {@link #close} run on the camera analysis thread. {@link #startRound} and {@link #stopRound} are called from the
 * UI thread: they only set "volatile" flags (a volatile variable is safely visible between threads) that process() reads on the next frame.
 */
public final class DribblePipeline {

    private static final String TAG = "DribblePipeline";
    private static final float SCORE_THRESHOLD = 0.30f;      // a big, close ball: a little lower than the shot tracker's 0.35
    private static final float IOU_THRESHOLD = 0.5f;

    /** Immutable result for the screen. Ball position is in UPRIGHT, UNMIRRORED picture pixels. */
    public static final class FrameResult {
        public final int frameWidth, frameHeight;
        public final double ballX, ballY, ballSize;
        public final int count;
        public final boolean live;
        public final double rate;
        public final DribbleRound.State state;
        public final double secondsLeft;
        public final double averagePerSecond;
        public final String hud;

        FrameResult(int w, int h, double bx, double by, double bs, int count, boolean live, double rate, DribbleRound.State state,
                    double secondsLeft, double avg, String hud) {
            this.frameWidth = w;
            this.frameHeight = h;
            this.ballX = bx;
            this.ballY = by;
            this.ballSize = bs;
            this.count = count;
            this.live = live;
            this.rate = rate;
            this.state = state;
            this.secondsLeft = secondsLeft;
            this.averagePerSecond = avg;
            this.hud = hud;
        }
    }

    private final Context context;
    private final String modelAsset;                        // null = no usable model file in assets/
    private YoloDetector detector;                          // created on the first frame, on the analysis thread
    private String detectorStatus = "";
    private final DribbleCounter counter = new DribbleCounter();
    private final DribbleRound round = new DribbleRound();
    private final MovingAverage inferMs = new MovingAverage(0.1);

    private volatile int pendingStartSeconds;               // > 0: the user pressed Start
    private volatile boolean pendingStop;

    private DetectionLog recorder;
    private boolean recorderFailed;
    private String recorderFile = "";

    public DribblePipeline(Context context) {
        this.context = context.getApplicationContext();
        this.modelAsset = findBallModel(this.context);
        if (modelAsset == null) detectorStatus = "no ball model (.tflite) in assets/";
    }

    /** The best ball model in assets/: our v1 ball+rim, else v2 ball+rim+person, else the stock COCO model (it knows "sports ball"). */
    private static String findBallModel(Context ctx) {
        String best = null;
        int bestRank = 0;
        try {
            String[] files = ctx.getAssets().list("");
            if (files != null) {
                for (String f : files) {
                    if (!f.endsWith(".tflite") || f.contains("_pose_")) continue;
                    int rank = 0;
                    if (f.contains("ballrim") && !f.contains("ballrimperson") && f.contains("_320_")) rank = 3;
                    else if (f.contains("ballrimperson") && f.contains("_320_")) rank = 2;
                    else if (f.contains("yolo26n_320_int8")) rank = 1;
                    if (rank > bestRank) {
                        bestRank = rank;
                        best = f;
                    }
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Can't list assets", e);
        }
        return best;
    }

    /** UI thread: begin the countdown for a round of {@code seconds}. */
    public void startRound(int seconds) {
        pendingStartSeconds = seconds;
    }

    /** UI thread: abandon the round and go back to READY. */
    public void stopRound() {
        pendingStop = true;
    }

    /** Analysis thread: handle one camera frame. */
    public FrameResult process(Bitmap frame, int rotation, long timestampMs, double fps) {
        double t = timestampMs / 1000.0;
        int uw = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
        int uh = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);

        if (detector == null && modelAsset != null && detectorStatus.isEmpty()) {
            try {
                detector = YoloDetector.create(context, modelAsset, ModelInfo.inputSizeFromFileName(modelAsset), YoloDetector.Backend.GPU);
                Log.i(TAG, "Ball detector " + modelAsset + " -> " + detector.getActiveAccelerator());
            } catch (Exception e) {
                Log.e(TAG, "Could not load the ball detector", e);
                detectorStatus = "load failed: " + e.getMessage();
            }
        }

        // Start / stop pressed on the screen since the last frame.
        int startSeconds = pendingStartSeconds;
        if (startSeconds > 0) {
            pendingStartSeconds = 0;
            counter.reset();
            round.start(t, startSeconds);
            openRecorder(uw, uh);
        }
        if (pendingStop) {
            pendingStop = false;
            round.reset();
            counter.reset();
            closeRecorder();
        }

        List<Detection> balls = new ArrayList<>();
        List<Detection> all = Collections.emptyList();
        if (detector != null) {
            try {
                all = detector.detect(frame, rotation, ModelInfo.labelsForFileName(modelAsset), SCORE_THRESHOLD, IOU_THRESHOLD);
                inferMs.add(detector.getLastInferenceMs());
            } catch (Exception e) {
                Log.e(TAG, "Detector failed, turning it off", e);
                detectorStatus = "error: " + e.getMessage();
                detector.close();
                detector = null;
            }
            for (Detection d : all) if ("ball".equals(d.label) || "sports ball".equals(d.label)) balls.add(d);
        }

        double bounceTime = counter.update(t, balls);
        DribbleRound.State before = round.state();
        round.update(t);
        if (!Double.isNaN(bounceTime)) {
            round.onBounce(bounceTime);
            record(() -> recorder.bounce(bounceTime));
        }
        if (recorder != null) {
            final List<Detection> toRecord = all;
            record(() -> recorder.frame(t, toRecord, false));
        }
        if (round.state() == DribbleRound.State.DONE && before != DribbleRound.State.DONE) closeRecorder();

        // The ball to draw: the best one this frame.
        Detection shown = null;
        for (Detection d : balls) if (shown == null || d.score > shown.score) shown = d;
        double bx = Double.NaN, by = Double.NaN, bs = Double.NaN;
        if (shown != null) {
            bx = (shown.left + shown.right) / 2.0;
            by = (shown.top + shown.bottom) / 2.0;
            bs = (shown.width() + shown.height()) / 2.0;
        }
        String hud = String.format(Locale.US, "%.0f FPS - %s%s", fps, detector == null ? (detectorStatus.isEmpty() ? "loading" : detectorStatus)
                : (String.format(Locale.US, "ball model %.0f ms", inferMs.get())), recorderFile.isEmpty() ? "" : " - REC " + recorderFile);
        return new FrameResult(uw, uh, bx, by, bs, round.count(), counter.isLive(t), counter.ratePerSecond(t), round.state(),
                round.secondsLeft(t), round.averagePerSecond(), hud);
    }

    /** A recorder action that may throw IOException (lambda-friendly). */
    private interface RecorderAction {
        void run() throws IOException;
    }

    private void record(RecorderAction action) {
        if (recorder == null || recorderFailed) return;
        try {
            action.run();
        } catch (IOException e) {
            Log.e(TAG, "Recording failed, turning it off", e);
            recorderFailed = true;
            closeRecorder();
        }
    }

    private void openRecorder(int w, int h) {
        closeRecorder();
        recorderFailed = false;
        try {
            File dir = context.getExternalFilesDir("sessions");
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) throw new IOException("sessions folder not available");
            recorderFile = "dribble_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".csv";
            recorder = new DetectionLog(new BufferedWriter(new FileWriter(new File(dir, recorderFile))), w, h,
                    modelAsset == null ? "none" : modelAsset, "front");
        } catch (IOException e) {
            Log.e(TAG, "Could not start the recording", e);
            recorder = null;
            recorderFile = "";
        }
    }

    private void closeRecorder() {
        if (recorder == null) return;
        try {
            recorder.close();
        } catch (IOException e) {
            Log.e(TAG, "Closing the recording failed", e);
        }
        recorder = null;
        recorderFile = "";
    }

    /** Analysis thread, after the last frame. */
    public void close() {
        closeRecorder();
        if (detector != null) detector.close();
        detector = null;
    }
}
```

- [ ] **Step 2: Build**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat assembleDebug -q`
Expected: build succeeds (no output). If `MovingAverage` is not found, it lives in `com.benchwarmer.ml` (same package, no import needed); if its constructor differs from `new MovingAverage(0.1)`, copy the form used in `VisionPipeline`.

- [ ] **Step 3: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/ml/DribblePipeline.java
git commit -m "DribblePipeline: ball detector + counter + round + recorder per front-camera frame

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

---

### Task 5: Dribble screen (overlay view, layout, activity, manifest)

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/ui/DribbleOverlayView.java`
- Create: `android/app/src/main/res/layout/activity_dribble.xml`
- Create: `android/app/src/main/java/com/benchwarmer/DribbleActivity.java`
- Modify: `android/app/src/main/AndroidManifest.xml` (register the activity)

**Interfaces:**
- Consumes: `DribblePipeline` and `DribblePipeline.FrameResult` (Task 4), `CameraSession.start(owner, previewView, analyzer, true)` (Task 3), `FpsCounter`, `FrameConverter.toRawBitmap(ImageProxy)`, styles `@style/PrimaryAction` and `@style/TonalAction`.
- Produces (used by Task 6): `DribbleActivity` (opened by the start screen with `new Intent(context, DribbleActivity.class)`; also startable from adb because it is exported without an intent filter).

- [ ] **Step 1: The overlay view**

Create `android/app/src/main/java/com/benchwarmer/ui/DribbleOverlayView.java`:

```java
package com.benchwarmer.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import com.benchwarmer.dribble.DribbleRound;
import com.benchwarmer.ml.DribblePipeline;

import java.util.Locale;

/**
 * Transparent layer on top of the (mirrored) front-camera preview: big dribble count, timer, dribbles per second, a green / red "live" light and a
 * marker on the ball.
 *
 * The preview of the FRONT camera is mirrored by CameraX (like a mirror) but the analysis picture, in which the ball position was found, is not.
 * So only when DRAWING the marker the x position is flipped; nothing else in the app uses the flipped coordinates.
 * The preview fills the view and is cropped at the edges (PreviewView "fillCenter"), so the same scale and offset are used here.
 */
public class DribbleOverlayView extends View {

    private final Paint bigPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint midPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;
    private volatile DribblePipeline.FrameResult result;

    public DribbleOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        dp = context.getResources().getDisplayMetrics().density;
        for (Paint p : new Paint[]{bigPaint, midPaint, smallPaint}) {
            p.setColor(Color.WHITE);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            p.setShadowLayer(6 * dp, 0, 2 * dp, Color.argb(200, 0, 0, 0));
        }
        bigPaint.setTextSize(120 * dp);
        midPaint.setTextSize(44 * dp);
        smallPaint.setTextSize(22 * dp);
        markerPaint.setStyle(Paint.Style.STROKE);
        markerPaint.setStrokeWidth(4 * dp);
        markerPaint.setColor(Color.rgb(255, 160, 40));
    }

    /** Called from the UI thread with the newest result. */
    public void setResult(DribblePipeline.FrameResult r) {
        result = r;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        DribblePipeline.FrameResult r = result;
        float w = getWidth(), h = getHeight();
        if (r == null) return;
        float cx = w / 2f;

        // Ball marker, mirrored like the preview.
        if (!Double.isNaN(r.ballX) && r.frameWidth > 0) {
            float scale = Math.max(w / r.frameWidth, h / r.frameHeight);
            float offX = (w - r.frameWidth * scale) / 2f, offY = (h - r.frameHeight * scale) / 2f;
            float x = w - (offX + (float) r.ballX * scale);
            float y = offY + (float) r.ballY * scale;
            canvas.drawCircle(x, y, Math.max(12 * dp, (float) r.ballSize * scale / 2f), markerPaint);
        }

        // Live light, top left.
        lightPaint.setColor(r.state == DribbleRound.State.RUNNING ? (r.live ? Color.rgb(46, 200, 100) : Color.rgb(230, 70, 60)) : Color.GRAY);
        canvas.drawCircle(36 * dp, 120 * dp, 14 * dp, lightPaint);
        smallPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(r.live ? "LIVE" : "DEAD", 58 * dp, 128 * dp, smallPaint);
        smallPaint.setTextAlign(Paint.Align.CENTER);

        switch (r.state) {
            case READY:
                canvas.drawText("Stand back, ball in view", cx, h * 0.35f, midPaint);
                canvas.drawText("Tap a start button", cx, h * 0.35f + 52 * dp, smallPaint);
                break;
            case COUNTDOWN:
                canvas.drawText(String.format(Locale.US, "%.0f", r.secondsLeft), cx, h * 0.5f, bigPaint);
                break;
            case RUNNING:
                canvas.drawText(String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                canvas.drawText(String.format(Locale.US, "%.1f per second", r.rate), cx, h * 0.38f + 56 * dp, midPaint);
                canvas.drawText(String.format(Locale.US, "%.0f s", r.secondsLeft), w - 70 * dp, 80 * dp, midPaint);
                break;
            case DONE:
                canvas.drawText(String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                canvas.drawText(String.format(Locale.US, "dribbles - %.1f per second", r.averagePerSecond), cx, h * 0.38f + 56 * dp, midPaint);
                break;
        }
    }
}
```

- [ ] **Step 2: The layout**

Create `android/app/src/main/res/layout/activity_dribble.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Dribble screen: front-camera preview, the overlay with the numbers, a status line and the start buttons. -->
<androidx.constraintlayout.widget.ConstraintLayout xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:app="http://schemas.android.com/apk/res-auto"
    android:id="@+id/dribbleRoot"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="@android:color/black"
    android:keepScreenOn="true">

    <androidx.camera.view.PreviewView
        android:id="@+id/dribblePreview"
        android:layout_width="0dp"
        android:layout_height="0dp"
        app:scaleType="fillCenter"
        app:layout_constraintBottom_toBottomOf="parent"
        app:layout_constraintEnd_toEndOf="parent"
        app:layout_constraintStart_toStartOf="parent"
        app:layout_constraintTop_toTopOf="parent" />

    <com.benchwarmer.ui.DribbleOverlayView
        android:id="@+id/dribbleOverlay"
        android:layout_width="0dp"
        android:layout_height="0dp"
        app:layout_constraintBottom_toBottomOf="@id/dribblePreview"
        app:layout_constraintEnd_toEndOf="@id/dribblePreview"
        app:layout_constraintStart_toStartOf="@id/dribblePreview"
        app:layout_constraintTop_toTopOf="@id/dribblePreview" />

    <TextView
        android:id="@+id/dribbleStatus"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_margin="10dp"
        android:background="@drawable/bg_chip"
        android:fontFamily="monospace"
        android:paddingStart="12dp"
        android:paddingTop="5dp"
        android:paddingEnd="12dp"
        android:paddingBottom="5dp"
        android:text="Starting camera..."
        android:textColor="@android:color/white"
        android:textSize="12sp"
        app:layout_constraintStart_toStartOf="parent"
        app:layout_constraintTop_toTopOf="parent" />

    <LinearLayout
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginBottom="12dp"
        android:orientation="horizontal"
        app:layout_constraintBottom_toBottomOf="parent"
        app:layout_constraintEnd_toEndOf="parent"
        app:layout_constraintStart_toStartOf="parent">

        <Button
            android:id="@+id/start30"
            style="@style/PrimaryAction"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="Start 30 s" />

        <Button
            android:id="@+id/start60"
            style="@style/PrimaryAction"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="Start 60 s" />

        <Button
            android:id="@+id/stopRound"
            style="@style/TonalAction"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:text="Stop" />
    </LinearLayout>
</androidx.constraintlayout.widget.ConstraintLayout>
```

- [ ] **Step 3: The activity**

Create `android/app/src/main/java/com/benchwarmer/DribbleActivity.java`:

```java
package com.benchwarmer;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.ImageProxy;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.camera.CameraSession;
import com.benchwarmer.camera.FpsCounter;
import com.benchwarmer.camera.FrameConverter;
import com.benchwarmer.ml.DribblePipeline;
import com.benchwarmer.ui.DribbleOverlayView;

/**
 * The dribble trainer screen (step 1: the dribble counter). Front camera, mirrored preview, count / timer / rate / live light on top.
 * All the thinking is in DribblePipeline (camera analysis thread); this class only wires the camera, the buttons and the overlay.
 */
public class DribbleActivity extends AppCompatActivity {

    private static final String TAG = "DribbleActivity";

    private PreviewView previewView;
    private DribbleOverlayView overlayView;
    private TextView statusText;
    private CameraSession cameraSession;
    private DribblePipeline pipeline;
    private final FpsCounter fpsCounter = new FpsCounter();            // analysis thread only
    private final FrameConverter frameConverter = new FrameConverter(); // analysis thread only

    // Android asks the user for the camera permission at runtime; the lambda runs with the answer. Must be created as a field.
    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    startCamera();
                } else {
                    statusText.setText("Camera permission is needed.\nAllow it in Settings > Apps > BenchWarmer.");
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_dribble);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.dribbleRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        previewView = findViewById(R.id.dribblePreview);
        overlayView = findViewById(R.id.dribbleOverlay);
        statusText = findViewById(R.id.dribbleStatus);
        cameraSession = new CameraSession(this);
        cameraSession.setAnalysisWidth(640);          // the ball is big and close: 640 px is plenty, and faster
        pipeline = new DribblePipeline(this);          // cheap: the model loads on the first frame

        findViewById(R.id.start30).setOnClickListener(v -> pipeline.startRound(30));
        findViewById(R.id.start60).setOnClickListener(v -> pipeline.startRound(60));
        findViewById(R.id.stopRound).setOnClickListener(v -> pipeline.stopRound());

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    private void startCamera() {
        statusText.setText("Loading the ball model...");
        cameraSession.start(this, previewView, this::analyzeFrame, true);          // true = front camera
    }

    /** Called by CameraX on the analysis thread for every frame. */
    private void analyzeFrame(ImageProxy image) {
        try {
            fpsCounter.onFrame(System.nanoTime());
            Bitmap frame = frameConverter.toRawBitmap(image);                      // sideways and reused: don't recycle
            int rotation = image.getImageInfo().getRotationDegrees();
            long timestampMs = image.getImageInfo().getTimestamp() / 1_000_000L;
            DribblePipeline.FrameResult result = pipeline.process(frame, rotation, timestampMs, fpsCounter.getFps());
            // Views may only be changed on the UI thread: hand the update over to it.
            runOnUiThread(() -> {
                overlayView.setResult(result);
                statusText.setText(result.hud);
            });
        } catch (RuntimeException e) {
            Log.e(TAG, "Frame analysis failed", e);
        } finally {
            image.close();                                                          // always, or CameraX stops sending frames
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        cameraSession.shutdown(pipeline::close);          // close the model on the analysis thread, after the last frame
    }
}
```

- [ ] **Step 4: Register the activity**

In `AndroidManifest.xml`, add this block directly after the `CalibrationActivity` element (before `</application>`):

```xml
        <!-- The dribble trainer: front camera, any orientation (a standing player at 2 m fits a portrait picture).
             exported="true" (without an intent filter) lets `adb shell am start -n com.benchwarmer/.DribbleActivity` open it for tests;
             a non-exported screen can only be opened from inside the app. -->
        <activity
            android:name=".DribbleActivity"
            android:exported="true"
            android:screenOrientation="fullSensor" />
```

- [ ] **Step 5: Build and test**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat assembleDebug testDebugUnitTest -q`
Expected: build succeeds, all tests pass.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/ui/DribbleOverlayView.java android/app/src/main/res/layout/activity_dribble.xml android/app/src/main/java/com/benchwarmer/DribbleActivity.java android/app/src/main/AndroidManifest.xml
git commit -m "Dribble screen: front camera, mirrored overlay with count, timer, rate and live light

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

---

### Task 6: Start screen (LaunchActivity) and launcher change

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/LaunchActivity.java`
- Create: `android/app/src/main/res/layout/activity_launch.xml`
- Modify: `android/app/src/main/AndroidManifest.xml` (move the LAUNCHER filter)

**Interfaces:**
- Consumes: `MainActivity` (shot tracker, unchanged), `DribbleActivity` (Task 5), styles `PrimaryAction`.
- Produces: the app's launcher activity. `MainActivity` stays exported so `adb shell am start -n com.benchwarmer/.MainActivity ...` still works.

- [ ] **Step 1: The layout**

Create `android/app/src/main/res/layout/activity_launch.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Start screen: two big buttons. -->
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@+id/launchRoot"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="#101B33"
    android:gravity="center"
    android:orientation="vertical"
    android:padding="24dp">

    <TextView
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginBottom="28dp"
        android:text="BenchWarmer"
        android:textColor="@android:color/white"
        android:textSize="32sp"
        android:textStyle="bold" />

    <Button
        android:id="@+id/openShots"
        style="@style/PrimaryAction"
        android:layout_width="match_parent"
        android:layout_height="96dp"
        android:maxWidth="420dp"
        android:text="Shot tracker"
        android:textSize="22sp" />

    <Button
        android:id="@+id/openDribble"
        style="@style/PrimaryAction"
        android:layout_width="match_parent"
        android:layout_height="96dp"
        android:maxWidth="420dp"
        android:text="Dribble trainer"
        android:textSize="22sp" />
</LinearLayout>
```

- [ ] **Step 2: The activity**

Create `android/app/src/main/java/com/benchwarmer/LaunchActivity.java`:

```java
package com.benchwarmer;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

/** The start screen: choose the shot tracker or the dribble trainer. Each opens its own full screen; Back returns here. */
public class LaunchActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_launch);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.launchRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            int pad = (int) (24 * getResources().getDisplayMetrics().density);      // 24 dp in pixels
            v.setPadding(bars.left + pad, bars.top + pad, bars.right + pad, bars.bottom + pad);
            return insets;
        });
        // An Intent is Android's message for "open this screen".
        findViewById(R.id.openShots).setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
        findViewById(R.id.openDribble).setOnClickListener(v -> startActivity(new Intent(this, DribbleActivity.class)));
    }
}
```

- [ ] **Step 3: Manifest: the start screen becomes the launcher**

In `AndroidManifest.xml`:
1. In the `MainActivity` element remove the whole `<intent-filter> ... </intent-filter>` block (keep `android:exported="true"` and `android:screenOrientation="sensorLandscape"`).
2. Add this element directly BEFORE the `MainActivity` element's comment block (right after `<application ...>`):

```xml
        <!-- The start screen (launcher): Shot tracker / Dribble trainer. -->
        <activity
            android:name=".LaunchActivity"
            android:exported="true"
            android:screenOrientation="fullSensor">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />

                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
```

- [ ] **Step 4: Build, test, install**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat assembleDebug testDebugUnitTest -q`
Expected: build succeeds, all tests pass.
Then (phone connected and unlocked): `"$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe" install -r app/build/outputs/apk/debug/app-debug.apk`
Check the shot tracker still opens directly: `adb shell am start -n com.benchwarmer/.MainActivity` shows the shooting screen (camera + score card). Check the launcher: `adb shell am start -n com.benchwarmer/.LaunchActivity` shows the two buttons.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/LaunchActivity.java android/app/src/main/res/layout/activity_launch.xml android/app/src/main/AndroidManifest.xml
git commit -m "Start screen with two big buttons (Shot tracker / Dribble trainer); it is now the launcher

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

---

### Task 7: Replay report for recorded dribble sessions

**Files:**
- Create: `android/app/src/test/java/com/benchwarmer/dribble/DribbleReplayReportTest.java`

**Interfaces:**
- Consumes: `DribbleCounter` (Task 1); the `dribble_*.csv` files written by `DribblePipeline` (Task 4): lines `frame,t,cls,score,x1,y1,x2,y2,moving` with marker rows `cls -1` and ball rows `cls 0`, plus `#bounce,<t>` lines.
- Produces: a printed report per file: bounces recorded live vs bounces found when the file is replayed. Report only; skipped when the folder has no files.

- [ ] **Step 1: Write the test**

Create `android/app/src/test/java/com/benchwarmer/dribble/DribbleReplayReportTest.java`:

```java
package com.benchwarmer.dribble;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Replays recorded dribble sessions (dribble_*.csv from the phone, pulled with adb into <repo>/test_videos/dribble/) through DribbleCounter and
 * prints how many bounces it finds next to the number the phone counted live. Compare both with the developer's own count of the round.
 * Report only; skipped when there are no files.
 */
public class DribbleReplayReportTest {

    private static final File DIR = new File("../../test_videos/dribble");

    @Test
    public void report() throws IOException {
        File[] files = DIR.listFiles((d, n) -> n.startsWith("dribble_") && n.endsWith(".csv"));
        assumeTrue("no dribble recordings in " + DIR, files != null && files.length > 0);
        StringBuilder out = new StringBuilder(String.format(Locale.US, "%n=== Dribble recordings replayed through DribbleCounter ===%n"));
        for (File f : files) {
            int liveBounces = 0;
            List<Double> times = new ArrayList<>();
            List<List<Detection>> frames = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (line.startsWith("#bounce,")) {
                        liveBounces++;
                    } else if (line.startsWith("#") || line.startsWith("frame")) {
                        continue;
                    } else {
                        String[] p = line.split(",");
                        if (p.length < 8) continue;
                        if (p[2].equals("-1")) {
                            times.add(Double.parseDouble(p[1]));
                            frames.add(new ArrayList<>());
                        } else if (p[2].equals("0") && !frames.isEmpty()) {
                            frames.get(frames.size() - 1).add(new Detection(0, "ball", Float.parseFloat(p[3]), Float.parseFloat(p[4]),
                                    Float.parseFloat(p[5]), Float.parseFloat(p[6]), Float.parseFloat(p[7])));
                        }
                    }
                }
            }
            DribbleCounter c = new DribbleCounter();
            for (int i = 0; i < times.size(); i++) c.update(times.get(i), frames.get(i));
            double seconds = times.isEmpty() ? 0 : times.get(times.size() - 1) - times.get(0);
            out.append(String.format(Locale.US, "%s: %d frames, %.0f s, counted live %d, replay %d%n", f.getName(), times.size(), seconds,
                    liveBounces, c.count()));
        }
        System.out.println(out);
    }
}
```

- [ ] **Step 2: Run it (it should skip) and the full suite**

Run: `JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat testDebugUnitTest -q`
Expected: all tests pass; `DribbleReplayReportTest` is skipped (no files yet).

- [ ] **Step 3: Commit**

```bash
git add android/app/src/test/java/com/benchwarmer/dribble/DribbleReplayReportTest.java
git commit -m "Replay report for recorded dribble sessions

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>"
```

---

### Task 8: On the phone, docs, and the acceptance check

**Files:**
- Modify: `docs/benchmarks.md` (append a section)
- Modify: `docs/superpowers/specs/2026-12-06-dribble-trainer-design.md` (the rate line, status)
- Modify: `CLAUDE.md` (progress log entry before the `**▶ STOPPED HERE` line)

**Interfaces:** consumes everything above; produces the measured numbers and the developer's trial results.

- [ ] **Step 1: Install and measure FPS on the phone (phone unlocked)**

```bash
cd android
export MSYS_NO_PATHCONV=1
ADB="$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe"
"$ADB" install -r app/build/outputs/apk/debug/app-debug.apk
"$ADB" shell am force-stop com.benchwarmer
"$ADB" logcat -c
"$ADB" shell am start -n com.benchwarmer/.DribbleActivity
sleep 30
"$ADB" logcat -d | grep -E "DribblePipeline|Ball detector|CameraSession"
```
Expected: log lines "Camera started" and "Ball detector yolo26n_320_ballrim_v1_int8.tflite -> GPU+CPU". Read the status chip on the phone: it shows "N FPS - ball model X ms". Record both numbers. Pass mark: at least 12 FPS. (`DribbleActivity` is exported in the manifest exactly so that adb can start it; if the start still fails, open it with the start screen's button.)

- [ ] **Step 2: The developer's real trials (needs the developer)**

Ask the developer to: lean the phone about 2 m away with the screen towards them, open the app, tap Dribble trainer, tap Start 30 s, dribble for the whole round, and say their own count. Repeat three times. Then also drop the ball in the middle of one round and watch the light. Pull the recordings:

```bash
"$ADB" pull /sdcard/Android/data/com.benchwarmer/files/sessions C:\Users\linsh\projects\BenchWarmer\test_videos\dribble_sessions
```
Copy only the `dribble_*.csv` files into `test_videos/dribble/` and run:
`JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat cleanTestDebugUnitTest testDebugUnitTest --tests '*DribbleReplayReportTest' -i` and read the printed lines.
Pass marks (spec): app count within 10 % of the developer's own count in all three trials; the light turns red within about 1 s after the drop.
If it fails: look at the replay numbers. Counts too LOW with many frames without a ball means the ball detector misses the close ball (next step: pick frames from the recording and test the detector, like `07_roi_test`). Counts too HIGH means jitter or a second ball: raise `Config.fallMinBalls`.

- [ ] **Step 3: Write the docs**

Append to `docs/benchmarks.md` a section "2026-12-0X - dribble trainer (front camera, ball detector only)" with: model file, picture size 640, FPS and ms from Step 1, thermal state. In the spec, change the rate line to "Rate = (bounces - 1) / (time between the first and the last bounce of the last 3 s)" and the status line to "implemented". Add a `CLAUDE.md` progress entry with the trial results (counts per trial, own counts, light check) and what is next (step 2: hand targets with pose).

- [ ] **Step 4: Full test run, commit and push**

```bash
cd android && JAVA_HOME='C:\Program Files\Android\Android Studio\jbr' ./gradlew.bat assembleDebug testDebugUnitTest -q
cd .. && git add docs CLAUDE.md && git commit -m "Dribble trainer step 1: phone measurements, trial results, docs

Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>" && git push
```
Expected: all tests pass; only commit and push when the trial numbers are written into the docs (not before).

---

## Self-Review (done while writing)

- **Spec coverage:** start screen (Task 6); front camera mirrored (Tasks 3, 5: only the marker is flipped); count + timer (Tasks 2, 5); dribbles per second + live light (Tasks 1, 5); bounce rule with the spec's thresholds, min gap, data-gap rule, live window, rate (Task 1, rate formula improved and flagged); `DribbleRound` (Task 2); `DribblePipeline` reusing the v1 detector (Task 4); recording with `camera=front` and `#bounce` lines (Tasks 3, 4, 7); `CameraPosition` untouched (nothing in the plan edits it); orientation follows the sensor (`fullSensor`, Tasks 5, 6); 640 px analysis (Task 5); unit tests of simulated dribbles with the spec's conditions (Task 1: 10 and 15 FPS, 30 % dropped, jitter, second ball, dropped ball, gap); phone acceptance (Task 8). Out of scope as in the spec: streaks, high scores, hand split, targets, microphone.
- **Placeholders:** none; every code step has full code. Task 8's docs step names what to write and where, because the numbers do not exist until the phone runs.
- **Type consistency:** `DribbleCounter.update(double, List<Detection>)` returns the bounce time (double, NaN = none) and is used that way in `DribblePipeline`; `DribbleRound.start(double, int)` / `update(double)` / `onBounce(double)` / `secondsLeft(double)` / `averagePerSecond()` match their tests and the pipeline; `FrameResult` field names (`ballX, ballY, ballSize, count, live, rate, state, secondsLeft, averagePerSecond, hud`) match `DribbleOverlayView`; `CameraSession.start(..., boolean)` matches `DribbleActivity`.
- **Known limit stated, not hidden:** a very fast dribble (4/s) at 10 FPS is not tested; a second ball that becomes the only visible ball after the real one disappears can capture the tracker (risk, not covered in step 1).
