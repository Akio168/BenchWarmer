# Dribble Trainer Step 2 (Free mode + Star game) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a mode choice (Timed / Free / Game) to the dribble screen: Free counts dribbles with no timer; Game is a 60 s round where falling stars are caught with either hand while the dribble is live.

**Architecture:** Pure-Java game logic (`StarGame`, `HandTracker`, `DribbleRound` free mode) with unit tests; `DribblePipeline` runs MediaPipe pose (lite, GPU first) on its own thread every 2nd frame (every 3rd when the phone is thermally severe) and feeds the hands and the dribble counter's live flag to `StarGame`; the overlay draws stars, hands, score; the activity switches modes and stores the best score in SharedPreferences.

**Tech Stack:** Java only (app code), JUnit 4, CameraX, MediaPipe tasks-vision (already a dependency), existing `LandmarkSmoother`, `PoseEstimator`, `DribbleCounter`, `DetectionLog`.

**Spec:** `docs/superpowers/specs/2026-12-16-dribble-game-design.md`

## Global Constraints

- App source is **Java only** (no Kotlin files in `src/`); no new dependencies.
- Game logic stays **plain Java with no Android imports** (`dribble/` package), unit-tested with JUnit 4 (`org.junit.Assert`, `@Test`), same style as `DribbleRoundTest`.
- Never block the UI thread; pose runs on its own single-thread executor; the analysis thread never waits for pose (a busy pose thread means that frame skips pose).
- Coordinates in the game: **picture-height units**: y in 0..1 (top to bottom), x in 0..aspect where aspect = frame width / frame height of the UPRIGHT analysis frame; x is already **mirrored** (display space), because the front-camera preview is mirrored.
- Numbers (all in `StarGameConfig`): star radius 0.075 (min 0.05, x0.95 per level), hand radius 0.09, base fall speed 0.30 picture-heights/s (x1.20 per level), spawn interval 1.2 s (x0.85 per level, min 0.45 s), level every 15 s (levels 0..3), 10 points per star, at most 4 stars, stars spawn in the middle 70 % of the width, 60 s round, first star 0.5 s after start.
- Hand tracking: wrist landmarks 15/16, visibility >= 0.5, forward prediction 0.1 s clamped to 0.15 picture-heights, hold 0.3 s then drop.
- Points only while the dribble is live; a star touched while dead disappears with no points.
- Pose runs only in Game mode (Timed and Free keep today's cost). Pose every 2nd frame, every 3rd when `PowerManager.getCurrentThermalStatus() >= THERMAL_STATUS_SEVERE`.
- Java string literals: write `"\n"` with the Edit tool; never push a Java source through a Python/shell heredoc that turns `\n` into a real line break.
- Build/test: from `android/`, `set JAVA_HOME=C:\Program Files\Android\Android Studio\jbr` then `gradlew.bat testDebugUnitTest -q` (Git Bash: `export JAVA_HOME="C:/Program Files/Android/Android Studio/jbr"; ./gradlew.bat testDebugUnitTest -q`). Read results from `app/build/test-results/testDebugUnitTest/*.xml`.
- Commit after each task (git user is already set; end commit messages with `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`), and push to `main` when the task's tests pass (standing permission).

## File Structure

Create:
- `android/app/src/main/java/com/benchwarmer/dribble/DribbleMode.java` - enum TIMED, FREE, GAME.
- `.../dribble/StarGameConfig.java` - every game number in one class.
- `.../dribble/StarGame.java` - stars, spawning, levels, catches, score.
- `.../dribble/HandTracker.java` - pose result -> smoothed, predicted, mirrored hand circles.
- `.../data/GameScoreStore.java` - best Game score in SharedPreferences.
- Tests: `android/app/src/test/java/com/benchwarmer/dribble/StarGameTest.java`, `HandTrackerTest.java`, `DribbleModeTest.java` is not needed; `DetectionLogGameLinesTest.java` in `.../shots/`.

Modify:
- `.../dribble/DribbleRound.java` (+ `DribbleRoundTest`) - free mode.
- `.../shots/DetectionLog.java` - `#hands` and `#star` lines.
- `.../ml/DribblePipeline.java` - modes, pose thread, hands, game, extended `FrameResult`.
- `.../ui/DribbleOverlayView.java` - stars, hands, score, per-mode texts.
- `.../DribbleActivity.java`, `res/layout/activity_dribble.xml` (+ `layout-land` if it exists for this screen; check) - mode buttons.
- `docs/benchmarks.md`, `CLAUDE.md`, `README.md`.

---

### Task 1: StarGameConfig + StarGame (pure Java, tests first)

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/dribble/StarGameConfig.java`
- Create: `android/app/src/main/java/com/benchwarmer/dribble/StarGame.java`
- Test: `android/app/src/test/java/com/benchwarmer/dribble/StarGameTest.java`

**Interfaces:**
- Produces (used by Tasks 2, 5, 6):
  - `StarGameConfig` public fields (see code below).
  - `StarGame(StarGameConfig cfg, double aspect)`, `void start(double t)`, `List<StarGame.Event> update(double t, List<StarGame.Hand> hands, boolean live)`, `StarGame.Snapshot snapshot(double t)`, `boolean isOver()`, `int score()`, plus `double speedAt(int level)`, `double radiusAt(int level)`, `double spawnIntervalAt(int level)`.
  - `StarGame.Hand(double x, double y, double radius)` with public final fields `x, y, radius`.
  - `StarGame.Event` with `type` (`EventType`: SPAWNED, CAUGHT, CAUGHT_DEAD, MISSED), `starId`, `t`, `x`, `y`, `points`.
  - `StarGame.Snapshot` with public final `double[] starX, starY, starRadius`, `int score, level, caught, missed`, `double lastCatchT, lastCatchX, lastCatchY, lastDeadCatchT` (NaN when none), `boolean over`.

- [ ] **Step 1: Write the failing tests**

Create `StarGameTest.java`:

```java
package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class StarGameTest {

    private static final List<StarGame.Hand> NO_HANDS = Collections.emptyList();

    private static StarGame newGame(StarGameConfig cfg) {
        StarGame g = new StarGame(cfg, 1.0);
        g.start(0.0);
        return g;
    }

    /** Steps the game from {@code from} to {@code to} in 0.05 s frames; returns every event. */
    private static List<StarGame.Event> run(StarGame g, double from, double to, List<StarGame.Hand> hands, boolean live) {
        List<StarGame.Event> all = new ArrayList<>();
        for (double t = from; t <= to + 1e-9; t += 0.05) all.addAll(g.update(t, hands, live));
        return all;
    }

    private static int count(List<StarGame.Event> events, StarGame.EventType type) {
        int n = 0;
        for (StarGame.Event e : events) if (e.type == type) n++;
        return n;
    }

    @Test
    public void firstStarAppearsAfterTheDelay_andFallsAtTheConfiguredSpeed() {
        StarGameConfig cfg = new StarGameConfig();
        StarGame g = newGame(cfg);
        run(g, 0.05, 0.45, NO_HANDS, true);
        assertEquals(0, g.snapshot(0.45).starX.length);                 // nothing before 0.5 s
        run(g, 0.5, 1.5, NO_HANDS, true);                               // spawns at 0.5, then falls for 1.0 s
        StarGame.Snapshot s = g.snapshot(1.5);
        assertTrue(s.starX.length >= 1);
        assertEquals(-cfg.starRadius + cfg.baseSpeed * 1.0, s.starY[0], 0.02);
    }

    @Test
    public void handOnAStarWhileLive_scoresTenAndRemovesIt() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 1.5, NO_HANDS, true);
        StarGame.Snapshot s = g.snapshot(1.5);
        List<StarGame.Hand> hands = Collections.singletonList(new StarGame.Hand(s.starX[0], s.starY[0], 0.09));
        List<StarGame.Event> ev = g.update(1.55, hands, true);
        assertEquals(1, count(ev, StarGame.EventType.CAUGHT));
        assertEquals(10, g.score());
        assertEquals(1, g.snapshot(1.55).caught);
        assertEquals(10, ev.get(0).points);
        assertEquals(1.55, g.snapshot(1.55).lastCatchT, 1e-9);
    }

    @Test
    public void handOnAStarWhileDead_scoresNothingButRemovesIt() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 1.5, NO_HANDS, true);
        StarGame.Snapshot s = g.snapshot(1.5);
        int before = s.starX.length;
        List<StarGame.Hand> hands = Collections.singletonList(new StarGame.Hand(s.starX[0], s.starY[0], 0.09));
        List<StarGame.Event> ev = g.update(1.55, hands, false);
        assertEquals(1, count(ev, StarGame.EventType.CAUGHT_DEAD));
        assertEquals(0, g.score());
        StarGame.Snapshot after = g.snapshot(1.55);
        assertEquals(before - 1, after.starX.length);
        assertEquals(1.55, after.lastDeadCatchT, 1e-9);
        assertTrue(Double.isNaN(after.lastCatchT));
    }

    @Test
    public void aHandTooFarAway_catchesNothing() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 1.5, NO_HANDS, true);
        StarGame.Snapshot s = g.snapshot(1.5);
        double reach = 0.09 + s.starRadius[0];
        List<StarGame.Hand> hands = Collections.singletonList(new StarGame.Hand(s.starX[0] + reach + 0.05, s.starY[0], 0.09));
        assertEquals(0, count(g.update(1.55, hands, true), StarGame.EventType.CAUGHT));
        assertEquals(0, g.score());
    }

    @Test
    public void eitherOfTwoHandsCanCatch() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 1.5, NO_HANDS, true);
        StarGame.Snapshot s = g.snapshot(1.5);
        List<StarGame.Hand> hands = new ArrayList<>();
        hands.add(new StarGame.Hand(0.0, 0.0, 0.09));                    // far away
        hands.add(new StarGame.Hand(s.starX[0], s.starY[0], 0.09));      // on the star
        assertEquals(1, count(g.update(1.55, hands, true), StarGame.EventType.CAUGHT));
    }

    @Test
    public void aStarThatReachesTheBottomIsMissed() {
        StarGame g = newGame(new StarGameConfig());
        List<StarGame.Event> ev = run(g, 0.05, 5.0, NO_HANDS, true);
        assertTrue(count(ev, StarGame.EventType.MISSED) >= 1);
        assertTrue(g.snapshot(5.0).missed >= 1);
        assertEquals(0, g.score());
    }

    @Test
    public void level_risesEvery15Seconds_andIsCappedAtThree() {
        StarGame g = newGame(new StarGameConfig());
        g.update(14.9, NO_HANDS, true);
        assertEquals(0, g.snapshot(14.9).level);
        g.update(15.0, NO_HANDS, true);
        assertEquals(1, g.snapshot(15.0).level);
        g.update(30.0, NO_HANDS, true);
        assertEquals(2, g.snapshot(30.0).level);
        g.update(45.0, NO_HANDS, true);
        assertEquals(3, g.snapshot(45.0).level);
        g.update(59.9, NO_HANDS, true);
        assertEquals(3, g.snapshot(59.9).level);
    }

    @Test
    public void speedGrows_radiusAndSpawnIntervalShrink_withTheLevel() {
        StarGameConfig cfg = new StarGameConfig();
        StarGame g = newGame(cfg);
        assertEquals(0.30, g.speedAt(0), 1e-9);
        assertEquals(0.36, g.speedAt(1), 1e-9);
        assertEquals(0.30 * 1.2 * 1.2 * 1.2, g.speedAt(3), 1e-9);
        assertEquals(0.075, g.radiusAt(0), 1e-9);
        assertEquals(0.075 * 0.95 * 0.95, g.radiusAt(2), 1e-9);
        assertEquals(0.05, g.radiusAt(30), 1e-9);                        // never below the minimum
        assertEquals(1.2, g.spawnIntervalAt(0), 1e-9);
        assertEquals(1.2 * 0.85, g.spawnIntervalAt(1), 1e-9);
        assertEquals(0.45, g.spawnIntervalAt(30), 1e-9);                 // never below the minimum
    }

    @Test
    public void neverMoreStarsThanTheLimit() {
        StarGameConfig cfg = new StarGameConfig();
        cfg.maxStars = 2;
        cfg.baseSpeed = 0.05;                                            // slow: stars pile up
        StarGame g = newGame(cfg);
        int most = 0;
        for (double t = 0.05; t < 20.0; t += 0.05) {
            g.update(t, NO_HANDS, true);
            most = Math.max(most, g.snapshot(t).starX.length);
        }
        assertEquals(2, most);
    }

    @Test
    public void roundEndsAtSixtySeconds_andNothingChangesAfterwards() {
        StarGame g = newGame(new StarGameConfig());
        run(g, 0.05, 59.9, NO_HANDS, true);
        assertFalse(g.isOver());
        g.update(60.0, NO_HANDS, true);
        assertTrue(g.isOver());
        assertTrue(g.snapshot(60.0).over);
        assertTrue(g.update(61.0, NO_HANDS, true).isEmpty());
    }

    @Test
    public void sameSeedGivesTheSameStars() {
        StarGame a = newGame(new StarGameConfig());
        StarGame b = newGame(new StarGameConfig());
        run(a, 0.05, 10.0, NO_HANDS, true);
        run(b, 0.05, 10.0, NO_HANDS, true);
        StarGame.Snapshot sa = a.snapshot(10.0), sb = b.snapshot(10.0);
        assertEquals(sa.starX.length, sb.starX.length);
        for (int i = 0; i < sa.starX.length; i++) assertEquals(sa.starX[i], sb.starX[i], 1e-12);
    }

    @Test
    public void starsSpawnInsideTheMiddleBandOfTheWidth() {
        StarGame g = new StarGame(new StarGameConfig(), 1.5);
        g.start(0.0);
        for (double t = 0.05; t < 30.0; t += 0.05) {
            for (StarGame.Event e : g.update(t, NO_HANDS, true)) {
                if (e.type == StarGame.EventType.SPAWNED) {
                    assertTrue(e.x >= 1.5 * 0.15 - 1e-9 && e.x <= 1.5 * 0.85 + 1e-9);
                }
            }
        }
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run (from `android/`): `./gradlew.bat testDebugUnitTest --tests "*StarGameTest" -q`
Expected: compile FAIL (`StarGame`, `StarGameConfig` do not exist).

- [ ] **Step 3: Write the implementation**

Create `StarGameConfig.java`:

```java
package com.benchwarmer.dribble;

/**
 * Every number of the star game in one place, so it is easy to tune. Lengths are in PICTURE-HEIGHT units (the full height of the camera picture is 1.0).
 * Plain Java, no Android.
 */
public final class StarGameConfig {
    public double roundSeconds = 60.0;
    public double levelSeconds = 15.0;       // every 15 s the next level starts
    public int maxLevel = 3;                 // levels 0..3 in a 60 s round
    public double starRadius = 0.075;        // level 0
    public double minStarRadius = 0.05;
    public double radiusShrink = 0.95;       // x per level
    public double handRadius = 0.09;         // used by HandTracker
    public double baseSpeed = 0.30;          // picture heights per second, level 0
    public double speedGrowth = 1.20;        // x per level
    public double spawnInterval = 1.2;       // seconds between stars, level 0
    public double spawnShrink = 0.85;        // x per level
    public double minSpawnInterval = 0.45;
    public double firstSpawnDelay = 0.5;
    public int pointsPerStar = 10;
    public int maxStars = 4;
    public double bandMin = 0.15, bandMax = 0.85;   // stars spawn between these fractions of the picture width
    public long seed = 1L;                   // fixed seed = repeatable rounds in tests
}
```

Create `StarGame.java`:

```java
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
 * Space: y runs 0 (top) .. 1 (bottom) in picture heights, x runs 0 .. aspect (picture width / height). Positions are in DISPLAY space (already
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

    /** @param aspect picture width / picture height of the upright analysis frame */
    public StarGame(StarGameConfig cfg, double aspect) {
        this.cfg = cfg;
        this.aspect = aspect;
        this.random = new Random(cfg.seed);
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
            } else if (s.y - s.radius > 1.0) {
                it.remove();
                missed++;
                events.add(new Event(EventType.MISSED, s.id, t, s.x, s.y, 0));
            }
        }
        return events;
    }

    private Star spawn(int level) {
        double x = aspect * (cfg.bandMin + random.nextDouble() * (cfg.bandMax - cfg.bandMin));
        double r = radiusAt(level);
        Star s = new Star(nextId++, x, -r, r, speedAt(level));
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
```

- [ ] **Step 4: Run to verify it passes**

Run: `./gradlew.bat testDebugUnitTest --tests "*StarGameTest" -q`
Expected: PASS (11 tests). If `firstStarAppearsAfterTheDelay...` is off by more than 0.02, check the 0.05 s stepping: the star spawns in the frame at t >= 0.5 and then moves 0.05 s per step.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/dribble/StarGameConfig.java android/app/src/main/java/com/benchwarmer/dribble/StarGame.java android/app/src/test/java/com/benchwarmer/dribble/StarGameTest.java
git commit -m "StarGame: falling stars, catches only while live, levels (pure Java + tests)"
```

---

### Task 2: HandTracker (pure Java, tests first)

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/dribble/HandTracker.java`
- Test: `android/app/src/test/java/com/benchwarmer/dribble/HandTrackerTest.java`

**Interfaces:**
- Consumes: `PoseResult` (`com.benchwarmer.ml`): public float arrays `x`, `y`, `visibility` (33 landmarks), constants `LEFT_WRIST = 15`, `RIGHT_WRIST = 16`; `LandmarkSmoother` (`com.benchwarmer.tracking`): `LandmarkSmoother(LandmarkSmoother.Config)`, `PoseResult update(double t, PoseResult raw)`, `Config.minCutoff` (public double); `StarGame.Hand` from Task 1.
- Produces (used by Task 5): `HandTracker(double aspect)`, `HandTracker(double aspect, HandTracker.Config cfg)`, `void update(double t, PoseResult pose)` (null = nothing new), `List<StarGame.Hand> hands(double t)`, `void reset()`; `HandTracker.Config` public fields `minVisibility = 0.5`, `holdSec = 0.3`, `predictSec = 0.1`, `maxShift = 0.15`, `jumpDist = 0.5`, `handRadius = 0.09`.

- [ ] **Step 1: Write the failing tests**

```java
package com.benchwarmer.dribble;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.PoseResult;

import org.junit.Test;

import java.util.List;

public class HandTrackerTest {

    /** A pose with only the two wrists set (normalised 0..1 picture coordinates). */
    private static PoseResult pose(double lx, double ly, float lv, double rx, double ry, float rv) {
        PoseResult p = new PoseResult();
        p.x[PoseResult.LEFT_WRIST] = (float) lx;
        p.y[PoseResult.LEFT_WRIST] = (float) ly;
        p.visibility[PoseResult.LEFT_WRIST] = lv;
        p.x[PoseResult.RIGHT_WRIST] = (float) rx;
        p.y[PoseResult.RIGHT_WRIST] = (float) ry;
        p.visibility[PoseResult.RIGHT_WRIST] = rv;
        return p;
    }

    @Test
    public void xIsMirroredForTheFrontCamera_andScaledByTheAspect() {
        HandTracker h = new HandTracker(1.5);
        h.update(1.0, pose(0.25, 0.60, 1f, 0.0, 0.0, 0f));
        List<StarGame.Hand> hands = h.hands(1.0);
        assertEquals(1, hands.size());
        assertEquals((1.0 - 0.25) * 1.5, hands.get(0).x, 1e-6);
        assertEquals(0.60, hands.get(0).y, 1e-6);
        assertEquals(0.09, hands.get(0).radius, 1e-9);
    }

    @Test
    public void aWristThePoseModelIsNotSureAboutIsIgnored() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.2f, 0.7, 0.5, 0.2f));
        assertTrue(h.hands(1.0).isEmpty());
    }

    @Test
    public void bothHandsAreReturned() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        assertEquals(2, h.hands(1.0).size());
    }

    @Test
    public void aLostHandIsHeldForThreeTenthsOfASecond_thenDropped() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        assertEquals(2, h.hands(1.2).size());
        assertTrue(h.hands(1.4).isEmpty());
    }

    @Test
    public void aNewPoseRefreshesTheHold() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        h.update(1.25, pose(0.3, 0.5, 0.9f, 0.7, 0.6, 0.9f));
        assertEquals(2, h.hands(1.5).size());
    }

    @Test
    public void aMovingWristIsPredictedForwardButNeverMoreThanTheLimit() {
        HandTracker.Config noPredict = new HandTracker.Config();
        noPredict.predictSec = 0.0;
        HandTracker plain = new HandTracker(1.0, noPredict);
        HandTracker predicting = new HandTracker(1.0);
        double[] xs = {0.50, 0.55, 0.60, 0.65, 0.70};     // 0.05 per 0.05 s = 1.0 picture-heights per second
        double t = 1.0;
        for (double x : xs) {
            plain.update(t, pose(x, 0.5, 1f, 0, 0, 0f));
            predicting.update(t, pose(x, 0.5, 1f, 0, 0, 0f));
            t += 0.05;
        }
        double tNow = t - 0.05;
        StarGame.Hand a = plain.hands(tNow).get(0), b = predicting.hands(tNow).get(0);
        double shift = Math.hypot(b.x - a.x, b.y - a.y);
        assertTrue("some prediction expected", shift > 0.01);
        assertTrue("prediction must be clamped, was " + shift, shift <= 0.15 + 1e-9);
        assertTrue("moving right in the picture = moving left on the mirrored screen", b.x < a.x);
    }

    @Test
    public void aHugeJumpIsNotTurnedIntoAHugeSpeed() {
        HandTracker h = new HandTracker(1.0);
        h.update(1.0, pose(0.1, 0.5, 1f, 0, 0, 0f));
        h.update(1.1, pose(0.9, 0.5, 1f, 0, 0, 0f));       // the pose model switched to another arm / person
        HandTracker.Config noPredict = new HandTracker.Config();
        noPredict.predictSec = 0.0;
        HandTracker ref = new HandTracker(1.0, noPredict);
        ref.update(1.0, pose(0.1, 0.5, 1f, 0, 0, 0f));
        ref.update(1.1, pose(0.9, 0.5, 1f, 0, 0, 0f));
        StarGame.Hand a = ref.hands(1.1).get(0), b = h.hands(1.1).get(0);
        assertEquals(a.x, b.x, 1e-9);                         // no extrapolation after a jump
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew.bat testDebugUnitTest --tests "*HandTrackerTest" -q`
Expected: compile FAIL (`HandTracker` does not exist).

- [ ] **Step 3: Write the implementation**

```java
package com.benchwarmer.dribble;

import com.benchwarmer.ml.PoseResult;
import com.benchwarmer.tracking.LandmarkSmoother;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the pose model's wrists into two hand circles for the star game.
 *
 * The pose model runs only 6-8 times a second and its wrist points jitter, so
 *  - the points go through {@link LandmarkSmoother} (One Euro filter),
 *  - a hand's position is pushed forward by its speed (about 0.1 s plus the time since the last pose result, never more than maxShift)
 *    to hide the pose delay,
 *  - a hand that was not seen is kept for holdSec, then dropped,
 *  - x is mirrored, because the front-camera preview is mirrored and the game works in what the player SEES.
 * Coordinates out: picture-height units, x in 0..aspect. Plain Java, no Android; tested in HandTrackerTest.
 */
public final class HandTracker {

    public static final class Config {
        public double minVisibility = 0.5;
        public double holdSec = 0.3;
        public double predictSec = 0.1;
        public double maxShift = 0.15;      // longest forward prediction, in picture heights
        public double jumpDist = 0.5;       // a wrist that moves farther than this between two pose results is a different arm: no speed from it
        public double handRadius = 0.09;
    }

    private static final class Wrist {
        boolean has;
        double x, y, vx, vy, t;
    }

    private static final int[] LANDMARKS = {PoseResult.LEFT_WRIST, PoseResult.RIGHT_WRIST};

    private final Config cfg;
    private final double aspect;
    private final LandmarkSmoother smoother;
    private final Wrist[] wrists = {new Wrist(), new Wrist()};

    public HandTracker(double aspect) {
        this(aspect, new Config());
    }

    public HandTracker(double aspect, Config cfg) {
        this.cfg = cfg;
        this.aspect = aspect;
        LandmarkSmoother.Config sc = new LandmarkSmoother.Config();
        sc.minCutoff = 2.5;                  // the pose model runs about 7 times a second here (same setting as the shooter skeleton)
        this.smoother = new LandmarkSmoother(sc);
    }

    /** @param pose the newest pose result (upright picture, normalised 0..1), or null when there is nothing new (then nothing changes) */
    public void update(double t, PoseResult pose) {
        if (pose == null) return;
        PoseResult s = smoother.update(t, pose);
        if (s == null) return;
        for (int i = 0; i < 2; i++) {
            int lm = LANDMARKS[i];
            if (pose.visibility[lm] < cfg.minVisibility) continue;        // keep the old position, it expires by itself
            double gx = (1.0 - s.x[lm]) * aspect;
            double gy = s.y[lm];
            Wrist w = wrists[i];
            if (w.has && t - w.t <= cfg.holdSec + 0.2) {
                double dt = Math.max(1e-3, t - w.t);
                if (Math.hypot(gx - w.x, gy - w.y) > cfg.jumpDist) {
                    w.vx = 0;
                    w.vy = 0;
                } else {
                    w.vx = 0.5 * w.vx + 0.5 * (gx - w.x) / dt;
                    w.vy = 0.5 * w.vy + 0.5 * (gy - w.y) / dt;
                }
            } else {
                w.vx = 0;
                w.vy = 0;
            }
            w.x = gx;
            w.y = gy;
            w.t = t;
            w.has = true;
        }
    }

    /** The hand circles at time {@code t} (empty when no wrist was seen within holdSec). */
    public List<StarGame.Hand> hands(double t) {
        List<StarGame.Hand> out = new ArrayList<>(2);
        for (Wrist w : wrists) {
            if (!w.has) continue;
            double age = t - w.t;
            if (age > cfg.holdSec) continue;
            double horizon = Math.max(0.0, age) + cfg.predictSec;
            double dx = w.vx * horizon, dy = w.vy * horizon;
            double len = Math.hypot(dx, dy);
            if (len > cfg.maxShift) {
                dx *= cfg.maxShift / len;
                dy *= cfg.maxShift / len;
            }
            out.add(new StarGame.Hand(w.x + dx, w.y + dy, cfg.handRadius));
        }
        return out;
    }

    public void reset() {
        for (Wrist w : wrists) w.has = false;
    }
}
```

- [ ] **Step 4: Run to verify it passes**

Run: `./gradlew.bat testDebugUnitTest --tests "*HandTrackerTest" -q`
Expected: PASS (7 tests). If the prediction test fails on `shift > 0.01`, print the smoothed positions: the One Euro filter lags a moving point, but velocity is taken from the smoothed positions, so it must still be clearly non-zero for 1.0 height/s.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/dribble/HandTracker.java android/app/src/test/java/com/benchwarmer/dribble/HandTrackerTest.java
git commit -m "HandTracker: smoothed, mirrored, predicted wrist circles from the pose model (pure Java + tests)"
```

---

### Task 3: DribbleMode + DribbleRound free mode

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/dribble/DribbleMode.java`
- Modify: `android/app/src/main/java/com/benchwarmer/dribble/DribbleRound.java`
- Test: append to `android/app/src/test/java/com/benchwarmer/dribble/DribbleRoundTest.java`

**Interfaces:**
- Produces (used by Tasks 5, 6): `enum DribbleMode { TIMED, FREE, GAME }`; on `DribbleRound`: `void startFree(double nowSec)`, `void finish(double nowSec)` (ends a RUNNING free round -> DONE), `boolean isFree()`, `double elapsed(double nowSec)` (seconds since the run began; frozen when DONE). Existing methods keep their behaviour.

- [ ] **Step 1: Write the failing tests** (append inside the class `DribbleRoundTest`, before the last `}`)

```java
    @Test
    public void freeRound_neverEndsByItself_andCountsEveryBounceUntilFinished() {
        DribbleRound r = new DribbleRound();
        r.startFree(10.0);
        assertEquals(DribbleRound.State.COUNTDOWN, r.update(11.0));
        assertEquals(DribbleRound.State.RUNNING, r.update(13.1));
        r.onBounce(13.5);
        r.onBounce(100.0);
        assertEquals(DribbleRound.State.RUNNING, r.update(500.0));      // still running after 8 minutes
        r.onBounce(500.0);
        assertEquals(3, r.count());
        assertTrue(r.isFree());
    }

    @Test
    public void freeRound_finishEndsItAndFreezesTheTimeAndAverage() {
        DribbleRound r = new DribbleRound();
        r.startFree(10.0);
        r.update(13.1);
        r.onBounce(14.0);
        r.onBounce(15.0);
        r.update(23.0);
        r.finish(23.0);
        assertEquals(DribbleRound.State.DONE, r.state());
        assertEquals(10.0, r.elapsed(99.0), 1e-9);                      // 23 - 13 (the run began at 13.0), frozen
        assertEquals(0.2, r.averagePerSecond(), 1e-9);                  // 2 bounces in 10 s
        r.onBounce(30.0);                                               // after the end: not counted
        assertEquals(2, r.count());
    }

    @Test
    public void freeRound_finishDuringTheCountdownDoesNothing() {
        DribbleRound r = new DribbleRound();
        r.startFree(10.0);
        r.update(11.0);
        r.finish(11.0);
        assertEquals(DribbleRound.State.COUNTDOWN, r.state());
    }

    @Test
    public void timedRound_isNotFree_andElapsedFollowsTheClock() {
        DribbleRound r = new DribbleRound();
        r.start(10.0, 30);
        r.update(20.0);
        assertFalse(r.isFree());
        assertEquals(7.0, r.elapsed(20.0), 1e-9);
        r.update(50.0);
        assertEquals(30.0, r.elapsed(99.0), 1e-9);
    }
```

Add imports at the top of `DribbleRoundTest.java` if missing: `import static org.junit.Assert.assertFalse;` and `import static org.junit.Assert.assertTrue;`.

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew.bat testDebugUnitTest --tests "*DribbleRoundTest" -q`
Expected: compile FAIL (`startFree`, `finish`, `isFree`, `elapsed` missing).

- [ ] **Step 3: Implement**

Create `DribbleMode.java`:

```java
package com.benchwarmer.dribble;

/** The three ways to use the dribble screen. */
public enum DribbleMode { TIMED, FREE, GAME }
```

Edit `DribbleRound.java`:

1. Add fields after `private int count;`:
```java
    private boolean free;                 // Free mode: no end time, the player ends it
    private double finishedAt;           // Free mode: when finish() was called
```
2. In `start(...)` add `this.free = false;` as the first statement.
3. Add methods (before `public int count()`):
```java
    /** Free mode: 3-2-1 countdown, then it runs until {@link #finish}. */
    public void startFree(double nowSec) {
        this.free = true;
        this.seconds = 0;
        this.runStart = nowSec + COUNTDOWN_SEC;
        this.runEnd = Double.POSITIVE_INFINITY;
        this.finishedAt = 0;
        this.count = 0;
        this.state = State.COUNTDOWN;
    }

    /** Free mode: the player pressed End. Only a RUNNING free round ends (during the countdown nothing happens). */
    public void finish(double nowSec) {
        if (free && state == State.RUNNING) {
            finishedAt = nowSec;
            runEnd = nowSec;
            state = State.DONE;
        }
    }

    public boolean isFree() {
        return free;
    }

    /** Seconds since the run began (0 before it). Frozen at the end of the round. */
    public double elapsed(double nowSec) {
        if (state == State.RUNNING) return Math.max(0.0, nowSec - runStart);
        if (state == State.DONE) return free ? Math.max(0.0, finishedAt - runStart) : seconds;
        return 0.0;
    }
```
4. Replace `averagePerSecond()` with:
```java
    public double averagePerSecond() {
        double duration = free ? Math.max(0.0, finishedAt - runStart) : seconds;
        return duration <= 0 ? 0 : count / duration;
    }
```
5. In `reset()` add `free = false;`.

Also update the class comment: "READY -> COUNTDOWN -> RUNNING (30 or 60 s, or until finish() in Free mode) -> DONE".

- [ ] **Step 4: Run to verify it passes**

Run: `./gradlew.bat testDebugUnitTest --tests "*DribbleRoundTest" -q`
Expected: PASS (the 5 old tests and 4 new ones).

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/dribble/DribbleMode.java android/app/src/main/java/com/benchwarmer/dribble/DribbleRound.java android/app/src/test/java/com/benchwarmer/dribble/DribbleRoundTest.java
git commit -m "DribbleRound: Free mode (no timer, End button) and DribbleMode enum"
```

---

### Task 4: Recording lines `#hands` and `#star`

**Files:**
- Modify: `android/app/src/main/java/com/benchwarmer/shots/DetectionLog.java` (add two methods after `bounce`)
- Test: `android/app/src/test/java/com/benchwarmer/shots/DetectionLogGameLinesTest.java`

**Interfaces:**
- Produces (used by Task 5): `void hands(double t, double lx, double ly, double rx, double ry) throws IOException` (NaN -> empty field), `void star(double t, String kind, int starId, double x, double y, int points) throws IOException`.
- Consumes: `DetectionLog(Writer out, int width, int height, String model, String camera)` (existing).

- [ ] **Step 1: Write the failing test**

```java
package com.benchwarmer.shots;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.StringWriter;

public class DetectionLogGameLinesTest {

    @Test
    public void handsAndStarLinesAreWrittenAsComments() throws IOException {
        StringWriter sw = new StringWriter();
        DetectionLog log = new DetectionLog(sw, 640, 480, "m", "front");
        log.hands(12.5, 0.4, 0.6, Double.NaN, Double.NaN);
        log.star(12.5, "caught", 3, 0.5, 0.42, 10);
        log.close();
        String text = sw.toString();
        assertTrue(text, text.contains("#hands,12.500,0.4000,0.6000,,\n"));
        assertTrue(text, text.contains("#star,12.500,caught,3,0.5000,0.4200,10\n"));
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `./gradlew.bat testDebugUnitTest --tests "*DetectionLogGameLinesTest" -q` -> compile FAIL.

- [ ] **Step 3: Implement** (in `DetectionLog.java`, after the `bounce` method; use the Edit tool)

```java
    /** Dribble game: where the two hand circles were at time {@code t} (picture-height units, mirrored x); NaN = not tracked (empty field). */
    public void hands(double t, double lx, double ly, double rx, double ry) throws IOException {
        out.write(String.format(Locale.US, "#hands,%.3f,%s,%s,%s,%s\n", t, num(lx), num(ly), num(rx), num(ry)));
    }

    /** Dribble game: a star event ("spawn", "caught", "caught-dead", "missed") with the star's id, position and the points it gave. */
    public void star(double t, String kind, int starId, double x, double y, int points) throws IOException {
        out.write(String.format(Locale.US, "#star,%.3f,%s,%d,%.4f,%.4f,%d\n", t, kind, starId, x, y, points));
    }

    private static String num(double v) {
        return Double.isNaN(v) ? "" : String.format(Locale.US, "%.4f", v);
    }
```

- [ ] **Step 4: Run to verify it passes**

Run: `./gradlew.bat testDebugUnitTest --tests "*DetectionLog*" -q` -> PASS (old DetectionLog tests too; readers ignore unknown `#` lines, check `ReplayTest`/`SessionEvaluator` still pass by running the full suite in Task 5).

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/shots/DetectionLog.java android/app/src/test/java/com/benchwarmer/shots/DetectionLogGameLinesTest.java
git commit -m "DetectionLog: #hands and #star lines for dribble game rounds"
```

---

### Task 5: DribblePipeline: modes, pose thread, hands, game

**Files:**
- Modify: `android/app/src/main/java/com/benchwarmer/ml/DribblePipeline.java`

**Interfaces:**
- Consumes: `DribbleMode`, `DribbleRound.startFree/finish/isFree/elapsed`, `StarGame`, `StarGameConfig`, `HandTracker` (Tasks 1-3), `DetectionLog.hands/star` (Task 4), `PoseEstimator.create(Context, boolean)` (returns a `PoseEstimator` or null/throws), `PoseEstimator.detect(Bitmap upright, long timestampMs)` -> `PoseResult` or null, `PoseEstimator.getLastInferenceMs()`, `FrameConverter.rotate(Bitmap, int)` (returns the SAME bitmap when rotation is 0 - the camera reuses it, so the pose input is copied into a pose-owned bitmap), `CocoLabels`.
- Produces (used by Task 6): 
  - `FrameResult` gains public final fields `DribbleMode mode`, `StarGame.Snapshot game` (null unless Game), `List<StarGame.Hand> hands`, `String poseStatus` ("off", "loading", "ready", "unavailable"), `double timeSec`.
  - `void startRound(int seconds)` (Timed, unchanged), `void startFree()`, `void startGame()`, `void stopRound()` (in a running Free round it ENDS the round with a summary; otherwise it abandons the round), `void prepareGame()` (UI thread: loads the pose model in the background; safe to call repeatedly).

This task has no JUnit test (Android classes); it is verified by compiling, the full unit suite, and Task 7's phone run.

- [ ] **Step 1: Imports and the request type**

Add to the imports (those not already present): `android.graphics.Canvas`, `android.os.Build`, `android.os.PowerManager`, `com.benchwarmer.dribble.DribbleMode`, `com.benchwarmer.dribble.HandTracker`, `com.benchwarmer.dribble.StarGame`, `com.benchwarmer.dribble.StarGameConfig`, `java.util.concurrent.ExecutorService`, `java.util.concurrent.Executors`, `java.util.concurrent.Future`, `java.util.concurrent.atomic.AtomicReference`. `AtomicInteger` is no longer needed after Step 3: remove the import if nothing else uses it.

- [ ] **Step 2: Extend `FrameResult`**

Replace the `FrameResult` class body (from `public static final class FrameResult {` to its closing brace) with:

```java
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
        public final DribbleMode mode;
        public final StarGame.Snapshot game;             // null unless the round is a Game round
        public final List<StarGame.Hand> hands;          // display space (mirrored), picture-height units; empty outside Game mode
        public final String poseStatus;                  // "off", "loading", "ready" or "unavailable"
        public final double timeSec;                     // this frame's time, for effects that fade out
        public final double elapsedSec;                  // seconds since the run began (Free mode shows it)

        FrameResult(int w, int h, double bx, double by, double bs, int count, boolean live, double rate, DribbleRound.State state,
                    double secondsLeft, double avg, String hud, DribbleMode mode, StarGame.Snapshot game, List<StarGame.Hand> hands,
                    String poseStatus, double timeSec, double elapsedSec) {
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
            this.mode = mode;
            this.game = game;
            this.hands = hands;
            this.poseStatus = poseStatus;
            this.timeSec = timeSec;
            this.elapsedSec = elapsedSec;
        }
    }
```

Update the two `new FrameResult(...)` calls (the "closed" one and the final one) in Step 6.

- [ ] **Step 3: Fields, start requests, pose loading**

Replace the line `private final AtomicInteger pendingStartSeconds = new AtomicInteger(0);   // > 0: the user pressed Start` with:

```java
    /** What the user asked for with a Start button (mode + length). Read AND cleared in one step with getAndSet. */
    private static final class StartRequest {
        final DribbleMode mode;
        final int seconds;

        StartRequest(DribbleMode mode, int seconds) {
            this.mode = mode;
            this.seconds = seconds;
        }
    }

    private final AtomicReference<StartRequest> pendingStart = new AtomicReference<>();
```

Add these fields next to the other fields (below `private final FramePacer pacer ...`):

```java
    // ---- Game mode: hands from the pose model ----
    private DribbleMode mode = DribbleMode.TIMED;              // analysis thread: the mode of the round that is running / was last started
    private final StarGameConfig gameConfig = new StarGameConfig();
    private StarGame game;                                      // created on the first frame (needs the picture's aspect)
    private HandTracker handTracker;
    private double gameAspect = -1;
    private final ExecutorService poseExecutor = Executors.newSingleThreadExecutor();    // MediaPipe lives on this thread only
    private PoseEstimator pose;                                 // created, used and closed on poseExecutor
    private volatile String poseStatus = "off";                 // "off" -> "loading" -> "ready" | "unavailable"
    private Future<PoseResult> poseFuture;                      // analysis thread only: the pose run in progress, or null
    private double poseSubmitT;
    private final FrameConverter poseRotator = new FrameConverter();    // analysis thread only
    private Bitmap poseInput;                                   // pose-owned upright copy of the frame (the camera reuses its bitmaps)
    private Canvas poseInputCanvas;
    private final MovingAverage poseMs = new MovingAverage(0.1);
    private int frameIndex;
    private int poseEvery = 2;
    private double nextThermalCheckT;
    private List<StarGame.Hand> lastHands = Collections.emptyList();
```

Replace the methods `startRound` and `stopRound` with:

```java
    /** UI thread: begin the countdown for a TIMED round of {@code seconds}. */
    public void startRound(int seconds) {
        pendingStart.set(new StartRequest(DribbleMode.TIMED, seconds));
    }

    /** UI thread: begin a FREE round (no timer; End/Stop ends it with a summary). */
    public void startFree() {
        pendingStart.set(new StartRequest(DribbleMode.FREE, 0));
    }

    /** UI thread: begin a GAME round (the star game, 60 s). Ignored unless the pose model is ready. */
    public void startGame() {
        if ("ready".equals(poseStatus)) pendingStart.set(new StartRequest(DribbleMode.GAME, (int) gameConfig.roundSeconds));
    }

    /** UI thread: in a running FREE round this ends it (summary); in any other state it abandons the round and goes back to READY. */
    public void stopRound() {
        pendingStop.set(true);
    }

    /** UI thread: load the pose model in the background (call when the player picks Game mode). Safe to call again. */
    public void prepareGame() {
        if (!"off".equals(poseStatus)) return;
        poseStatus = "loading";
        poseExecutor.execute(() -> {
            try {
                pose = PoseEstimator.create(context, true);
                poseStatus = pose == null ? "unavailable" : "ready";
            } catch (Exception e) {
                Log.e(TAG, "Pose model could not start", e);
                poseStatus = "unavailable";
            }
        });
    }
```

- [ ] **Step 4: Handle Stop/Start with modes** (in `process`)

Replace the block from the comment `// Start / stop pressed on the screen since the last frame...` through the end of the `if (startSeconds > 0) { ... }` block with:

```java
        // Start / stop pressed on the screen since the last frame. Stop is handled FIRST, so "Stop then Start" ends as a started
        // round and "Start then Stop" never leaves an empty recording file behind.
        if (pendingStop.getAndSet(false)) {
            if (mode == DribbleMode.FREE && round.state() == DribbleRound.State.RUNNING) {
                round.finish(t);                          // End: keep the count and show the summary
                closeRecorderNextFrame = true;
            } else {
                round.reset();
                counter.reset();
                resetGame();
                closeRecorder();
                closeRecorderNextFrame = false;
            }
        }
        StartRequest request = pendingStart.getAndSet(null);
        if (request != null) {
            // Start guard: only begin a new round from READY or DONE. A second tap while the countdown or a round is
            // running is ignored, so a double tap cannot wipe a live count.
            DribbleRound.State s = round.state();
            if (s == DribbleRound.State.READY || s == DribbleRound.State.DONE) {
                counter.reset();
                resetGame();
                mode = request.mode;
                if (mode == DribbleMode.FREE) round.startFree(t);
                else round.start(t, request.seconds);
                closeRecorderNextFrame = false;
                openRecorder(uw, uh);
            }
        }
        frameIndex++;
```

Add the helper method (anywhere in the class):

```java
    private void resetGame() {
        game = null;                                               // Step 5 creates a fresh game when the next Game round runs
        if (handTracker != null) handTracker.reset();
        lastHands = Collections.emptyList();
        poseFuture = null;                                         // a pose run in progress is simply ignored when it ends
    }
```

- [ ] **Step 5: Pose, hands and the game each frame**

Insert after the line `double bounceTime = counter.update(t, balls);` ... the existing block that updates `round`/bounces stays; AFTER the line `if (!Double.isNaN(bounceTime)) {...}` block and BEFORE `if (recorder != null) {` insert:

```java
        // ---- Game mode: hands from the pose model, then the star game ----
        StarGame.Snapshot gameSnapshot = null;
        DribbleRound.State roundNow = round.state();
        boolean gameRound = mode == DribbleMode.GAME && (roundNow == DribbleRound.State.COUNTDOWN || roundNow == DribbleRound.State.RUNNING
                || roundNow == DribbleRound.State.DONE);
        if (gameRound) {
            double aspect = uw / (double) uh;
            if (game == null || Math.abs(aspect - gameAspect) > 1e-6) {
                gameAspect = aspect;
                game = new StarGame(gameConfig, aspect);
                handTracker = new HandTracker(aspect);
            }
            if (roundNow == DribbleRound.State.COUNTDOWN || roundNow == DribbleRound.State.RUNNING) stepPose(frame, rotation, timestampMs, t);
            if (roundNow == DribbleRound.State.RUNNING && before != DribbleRound.State.RUNNING) game.start(t);     // the run began now
            if (roundNow == DribbleRound.State.RUNNING) {
                lastHands = handTracker.hands(t);
                List<StarGame.Event> events = game.update(t, lastHands, counter.isLive(t));
                recordGameEvents(t, events);
            }
            gameSnapshot = game.snapshot(t);
        }
```
(`before` is declared just above as `DribbleRound.State before = round.state();` - it must be read BEFORE `round.update(t)`, which the existing code already does.)

Add these methods:

```java
    /** Every 2nd frame (3rd when the phone is very hot): hand the frame to the pose thread, and collect the finished result. Never waits. */
    private void stepPose(Bitmap frame, int rotation, long timestampMs, double t) {
        if (!"ready".equals(poseStatus) || pose == null) return;
        if (poseFuture != null && poseFuture.isDone()) {
            try {
                PoseResult r = poseFuture.get();
                if (r != null) {
                    handTracker.update(poseSubmitT, r);
                    poseMs.add(pose.getLastInferenceMs());
                    final List<StarGame.Hand> now = handTracker.hands(poseSubmitT);
                    record(() -> recorder.hands(poseSubmitT, now.size() > 0 ? now.get(0).x : Double.NaN, now.size() > 0 ? now.get(0).y : Double.NaN,
                            now.size() > 1 ? now.get(1).x : Double.NaN, now.size() > 1 ? now.get(1).y : Double.NaN));
                }
            } catch (Exception e) {
                Log.e(TAG, "Pose run failed", e);
            }
            poseFuture = null;
        }
        if (t >= nextThermalCheckT) {
            nextThermalCheckT = t + 5.0;
            poseEvery = thermalSevere() ? 3 : 2;
        }
        if (poseFuture == null && frameIndex % poseEvery == 0) {
            Bitmap upright = copyUpright(frame, rotation);
            final PoseEstimator p = pose;
            final long ts = timestampMs;
            poseSubmitT = t;
            poseFuture = poseExecutor.submit(() -> p.detect(upright, ts));
        }
    }

    /** The upright picture in a bitmap that only the pose thread uses until its run ends (FrameConverter.rotate returns the camera's own bitmap when rotation is 0). */
    private Bitmap copyUpright(Bitmap frame, int rotation) {
        Bitmap upright = poseRotator.rotate(frame, rotation);
        if (poseInput == null || poseInput.getWidth() != upright.getWidth() || poseInput.getHeight() != upright.getHeight()) {
            poseInput = Bitmap.createBitmap(upright.getWidth(), upright.getHeight(), Bitmap.Config.ARGB_8888);
            poseInputCanvas = new Canvas(poseInput);
        }
        poseInputCanvas.drawBitmap(upright, 0, 0, null);
        return poseInput;
    }

    private boolean thermalSevere() {
        if (Build.VERSION.SDK_INT < 29) return false;                   // getCurrentThermalStatus needs Android 10
        PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.getCurrentThermalStatus() >= PowerManager.THERMAL_STATUS_SEVERE;
    }

    private void recordGameEvents(double t, List<StarGame.Event> events) {
        for (StarGame.Event e : events) {
            final String kind;
            switch (e.type) {
                case SPAWNED: kind = "spawn"; break;
                case CAUGHT: kind = "caught"; break;
                case CAUGHT_DEAD: kind = "caught-dead"; break;
                default: kind = "missed"; break;
            }
            record(() -> recorder.star(e.t, kind, e.starId, e.x, e.y, e.points));
        }
    }
```
Note: `record(RecorderAction)` lambdas capture `e` and `kind`: both are effectively final inside the loop; `kind` is assigned once in the switch (a `final String kind;` with assignments in every case is allowed).

- [ ] **Step 6: HUD and the two `FrameResult` constructions**

At the HUD string, append the pose time in Game mode: replace the `String hud = ...` statement's inner `String.format(Locale.US, "ball model %.0f ms, colour %.1f ms", inferMs.get(), colourMs.get())` with:

```java
String.format(Locale.US, "ball model %.0f ms, colour %.1f ms%s", inferMs.get(), colourMs.get(),
                        mode == DribbleMode.GAME && "ready".equals(poseStatus) ? String.format(Locale.US, ", pose %.0f ms (every %d)", poseMs.get(), poseEvery) : "")
```

Replace the final `return new FrameResult(uw, uh, bx, by, bs, round.count(), ...)` with:

```java
        return new FrameResult(uw, uh, bx, by, bs, round.count(), counter.isLive(t), counter.ratePerSecond(t), round.state(),
                round.secondsLeft(t), round.averagePerSecond(), hud, mode, gameSnapshot, gameRound ? lastHands : Collections.<StarGame.Hand>emptyList(),
                poseStatus, t, round.elapsed(t));
```
and the "closed" return with:

```java
            return new FrameResult(uw, uh, Double.NaN, Double.NaN, Double.NaN, round.count(), false, 0, round.state(), 0,
                    round.averagePerSecond(), "closed", mode, null, Collections.<StarGame.Hand>emptyList(), poseStatus, t, round.elapsed(t));
```

- [ ] **Step 7: Close the pose thread**

In `close()` (at the end of the method, after `detector = null;`) add:

```java
        poseExecutor.execute(() -> {
            if (pose != null) pose.close();
            pose = null;
        });
        poseExecutor.shutdown();
```

- [ ] **Step 8: Compile and run the whole suite**

Run: `./gradlew.bat testDebugUnitTest -q` and `./gradlew.bat assembleDebug -q`
Expected: BUILD SUCCESSFUL, all tests pass (the Activity and overlay still compile because `startRound(int)`/`stopRound()` kept their signatures and `FrameResult` only gained fields; if `DribbleOverlayView` or `DribbleActivity` construct `FrameResult` anywhere, fix the call).

- [ ] **Step 9: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/ml/DribblePipeline.java
git commit -m "DribblePipeline: Free and Game modes, pose thread every 2nd frame, hands and star game"
```

---

### Task 6: Screen: mode buttons, stars, hands, scores

**Files:**
- Create: `android/app/src/main/java/com/benchwarmer/data/GameScoreStore.java`
- Modify: `android/app/src/main/res/layout/activity_dribble.xml` (and `res/layout-land/activity_dribble.xml` if it exists; check with `ls`)
- Modify: `android/app/src/main/java/com/benchwarmer/DribbleActivity.java`
- Modify: `android/app/src/main/java/com/benchwarmer/ui/DribbleOverlayView.java`

**Interfaces:**
- Consumes: Task 5's `DribblePipeline.startRound/startFree/startGame/stopRound/prepareGame`, `FrameResult` new fields, `DribbleMode`, `StarGame.Snapshot`.
- Produces: `GameScoreStore(Context)`, `int best()`, `boolean submit(int score)` (true when it is a new best); `DribbleOverlayView.setSelectedMode(DribbleMode)`, `DribbleOverlayView.setBestScore(int)`, `DribbleOverlayView.setNewBest(boolean)`.

No JUnit tests (Android views). Verified by compiling, then on the phone in Task 7.

- [ ] **Step 1: GameScoreStore**

```java
package com.benchwarmer.data;

import android.content.Context;
import android.content.SharedPreferences;

/** The best Star game score on this phone (one number in SharedPreferences, no database yet). */
public final class GameScoreStore {

    private static final String PREFS = "benchwarmer_dribble";
    private static final String KEY_BEST = "best_star_score";

    private final SharedPreferences prefs;

    public GameScoreStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public int best() {
        return prefs.getInt(KEY_BEST, 0);
    }

    /** @return true when {@code score} is a new best (and it was saved) */
    public boolean submit(int score) {
        if (score > best()) {
            prefs.edit().putInt(KEY_BEST, score).apply();
            return true;
        }
        return false;
    }
}
```

- [ ] **Step 2: Layout** - in `activity_dribble.xml` replace the bottom `LinearLayout` (the one holding `start30`, `start60`, `stopRound`) with a vertical container holding a mode row above the start row:

```xml
    <LinearLayout
        android:layout_width="0dp"
        android:layout_height="wrap_content"
        android:layout_marginStart="8dp"
        android:layout_marginEnd="8dp"
        android:layout_marginBottom="12dp"
        android:orientation="vertical"
        app:layout_constraintBottom_toBottomOf="parent"
        app:layout_constraintEnd_toEndOf="parent"
        app:layout_constraintStart_toStartOf="parent">

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="horizontal">

            <Button
                android:id="@+id/modeTimed"
                style="@style/TonalAction"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:text="Timed" />

            <Button
                android:id="@+id/modeFree"
                style="@style/TonalAction"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:text="Free" />

            <Button
                android:id="@+id/modeGame"
                style="@style/TonalAction"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:text="Game" />
        </LinearLayout>

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="horizontal">

            <Button
                android:id="@+id/start30"
                style="@style/PrimaryAction"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:text="30 s" />

            <Button
                android:id="@+id/start60"
                style="@style/PrimaryAction"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:text="60 s" />

            <Button
                android:id="@+id/stopRound"
                style="@style/TonalAction"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:text="Stop" />
        </LinearLayout>
    </LinearLayout>
```
If a `layout-land/activity_dribble.xml` exists, make the same change there.

- [ ] **Step 3: Activity** - in `DribbleActivity.java`:

Add imports `android.view.View`, `com.benchwarmer.data.GameScoreStore`, `com.benchwarmer.dribble.DribbleMode`.

Add fields:
```java
    private Button modeTimedButton, modeFreeButton, modeGameButton, stopButton;
    private DribbleMode selectedMode = DribbleMode.TIMED;
    private GameScoreStore scoreStore;
    private boolean scoreSubmitted;                       // the finished Game round's score was already stored
```

In `onCreate`, replace the three lines that set the start button listeners (`start30Button.setOnClickListener...`, `start60Button...`, `findViewById(R.id.stopRound)...`) with:

```java
        scoreStore = new GameScoreStore(this);
        overlayView.setBestScore(scoreStore.best());
        stopButton = findViewById(R.id.stopRound);
        modeTimedButton = findViewById(R.id.modeTimed);
        modeFreeButton = findViewById(R.id.modeFree);
        modeGameButton = findViewById(R.id.modeGame);
        modeTimedButton.setOnClickListener(v -> selectMode(DribbleMode.TIMED));
        modeFreeButton.setOnClickListener(v -> selectMode(DribbleMode.FREE));
        modeGameButton.setOnClickListener(v -> selectMode(DribbleMode.GAME));
        start30Button.setOnClickListener(v -> {
            scoreSubmitted = false;
            overlayView.setNewBest(false);
            if (selectedMode == DribbleMode.TIMED) pipeline.startRound(30);
            else if (selectedMode == DribbleMode.FREE) pipeline.startFree();
            else pipeline.startGame();
        });
        start60Button.setOnClickListener(v -> pipeline.startRound(60));
        stopButton.setOnClickListener(v -> pipeline.stopRound());
        selectMode(DribbleMode.TIMED);
```

Add the method:

```java
    /** Switches the screen to a mode: the button labels, which buttons exist, and (for Game) starts loading the pose model. */
    private void selectMode(DribbleMode mode) {
        if (lastState == DribbleRound.State.COUNTDOWN || lastState == DribbleRound.State.RUNNING) return;     // not during a round
        selectedMode = mode;
        overlayView.setSelectedMode(mode);
        modeTimedButton.setAlpha(mode == DribbleMode.TIMED ? 1f : 0.5f);
        modeFreeButton.setAlpha(mode == DribbleMode.FREE ? 1f : 0.5f);
        modeGameButton.setAlpha(mode == DribbleMode.GAME ? 1f : 0.5f);
        switch (mode) {
            case TIMED:
                start30Button.setText("30 s");
                start60Button.setVisibility(View.VISIBLE);
                stopButton.setText("Stop");
                break;
            case FREE:
                start30Button.setText("Start");
                start60Button.setVisibility(View.GONE);
                stopButton.setText("End");
                break;
            case GAME:
                start30Button.setText("Play");
                start60Button.setVisibility(View.GONE);
                stopButton.setText("Stop");
                pipeline.prepareGame();
                break;
        }
    }
```

In `analyzeFrame`'s `runOnUiThread` block, replace the "start buttons" lines with:

```java
                lastState = result.state;
                boolean canStart = result.state == DribbleRound.State.READY || result.state == DribbleRound.State.DONE;
                boolean gameReady = "ready".equals(result.poseStatus);
                start30Button.setEnabled(canStart && (selectedMode != DribbleMode.GAME || gameReady));
                start60Button.setEnabled(canStart);
                modeTimedButton.setEnabled(canStart);
                modeFreeButton.setEnabled(canStart);
                modeGameButton.setEnabled(canStart && !"unavailable".equals(result.poseStatus));
                overlayView.setPoseStatus(result.poseStatus);
                if (result.mode == DribbleMode.GAME && result.state == DribbleRound.State.DONE && result.game != null && !scoreSubmitted) {
                    scoreSubmitted = true;
                    overlayView.setNewBest(scoreStore.submit(result.game.score));
                    overlayView.setBestScore(scoreStore.best());
                }
```
and add `overlayView.setPoseStatus(String)` in Step 4.

- [ ] **Step 4: Overlay** - in `DribbleOverlayView.java`:

Add imports `android.graphics.Path`, `com.benchwarmer.dribble.DribbleMode`, `com.benchwarmer.dribble.StarGame`, `java.util.List`.

Add fields:
```java
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path starPath = new Path();
    private volatile DribbleMode selectedMode = DribbleMode.TIMED;
    private volatile int bestScore;
    private volatile boolean newBest;
    private volatile String poseStatus = "off";
```
In the constructor, after the `markerPaint` setup:
```java
        starPaint.setColor(Color.rgb(255, 214, 10));
        starEdgePaint.setStyle(Paint.Style.STROKE);
        starEdgePaint.setStrokeWidth(3 * dp);
        starEdgePaint.setColor(Color.rgb(255, 140, 0));
        handPaint.setStyle(Paint.Style.STROKE);
        handPaint.setStrokeWidth(4 * dp);
        handPaint.setColor(Color.rgb(80, 220, 255));
```
Setters (after `setResult`):
```java
    public void setSelectedMode(DribbleMode m) { selectedMode = m; invalidate(); }
    public void setBestScore(int s) { bestScore = s; invalidate(); }
    public void setNewBest(boolean b) { newBest = b; invalidate(); }
    public void setPoseStatus(String s) { poseStatus = s; invalidate(); }
```

Replace the `switch (r.state) {...}` block of `onDraw` with a mode-aware version (the ball marker and the live light code above it stay):

```java
        boolean game = r.mode == DribbleMode.GAME;
        boolean free = r.mode == DribbleMode.FREE;
        switch (r.state) {
            case READY:
                drawFitted(canvas, selectedMode == DribbleMode.GAME ? "Catch the stars" : "Stand back, ball in view", cx, h * 0.35f, midPaint);
                String hint = selectedMode == DribbleMode.GAME
                        ? ("loading".equals(poseStatus) ? "Loading hand tracking..." : "unavailable".equals(poseStatus) ? "Hand tracking unavailable"
                        : "Keep dribbling, touch stars with either hand. Best " + bestScore)
                        : selectedMode == DribbleMode.FREE ? "Tap Start, tap End when you are done" : "Tap a start button";
                drawFitted(canvas, hint, cx, h * 0.35f + 52 * dp, smallPaint);
                break;
            case COUNTDOWN:
                drawFitted(canvas, String.format(Locale.US, "%.0f", r.secondsLeft), cx, h * 0.5f, bigPaint);
                break;
            case RUNNING:
                if (game) {
                    drawGame(canvas, r, w, h, cx);
                } else if (free) {
                    drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "%.1f per second", r.rate), cx, h * 0.38f + 56 * dp, midPaint);
                    drawFitted(canvas, formatTime(r.elapsedSec), w - 80 * dp, 80 * dp, midPaint);
                } else {
                    drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "%.1f per second", r.rate), cx, h * 0.38f + 56 * dp, midPaint);
                    drawFitted(canvas, String.format(Locale.US, "%.0f s", r.secondsLeft), w - 70 * dp, 80 * dp, midPaint);
                }
                break;
            case DONE:
                if (game && r.game != null) {
                    drawFitted(canvas, String.valueOf(r.game.score), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "points - %d stars caught, %d missed", r.game.caught, r.game.missed), cx, h * 0.38f + 56 * dp, midPaint);
                    drawFitted(canvas, newBest ? "New best!" : "Best " + bestScore, cx, h * 0.38f + 104 * dp, midPaint);
                    drawFitted(canvas, String.format(Locale.US, "%d dribbles", r.count), cx, h * 0.38f + 148 * dp, smallPaint);
                } else if (free) {
                    drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "dribbles in %s - %.1f per second", formatTime(r.elapsedSec), r.averagePerSecond), cx, h * 0.38f + 56 * dp, midPaint);
                } else {
                    drawFitted(canvas, String.valueOf(r.count), cx, h * 0.38f, bigPaint);
                    drawFitted(canvas, String.format(Locale.US, "dribbles - %.1f per second", r.averagePerSecond), cx, h * 0.38f + 56 * dp, midPaint);
                }
                break;
        }
```
Add these methods:

```java
    private static String formatTime(double seconds) {
        int s = (int) Math.round(seconds);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    /** Game round: stars, hand circles, score, level, time and a hint when the dribble is dead. Game coordinates are already in display space. */
    private void drawGame(Canvas canvas, DribblePipeline.FrameResult r, float w, float h, float cx) {
        float scale = Math.max(w / r.frameWidth, h / r.frameHeight);
        float offX = (w - r.frameWidth * scale) / 2f, offY = (h - r.frameHeight * scale) / 2f;
        float unit = r.frameHeight * scale;                       // one picture height in pixels
        StarGame.Snapshot g = r.game;
        if (g != null) {
            for (int i = 0; i < g.starX.length; i++) {
                drawStar(canvas, offX + (float) g.starX[i] * unit, offY + (float) g.starY[i] * unit, (float) g.starRadius[i] * unit, r.live);
            }
            if (!Double.isNaN(g.lastCatchT) && r.timeSec - g.lastCatchT < 0.5) {            // "+10" rises where the star was caught
                float rise = (float) (r.timeSec - g.lastCatchT) * 80 * dp;
                drawFitted(canvas, "+10", offX + (float) g.lastCatchX * unit, offY + (float) g.lastCatchY * unit - rise, midPaint);
            }
            drawFitted(canvas, String.valueOf(g.score), cx, h * 0.18f, bigPaint);
            drawFitted(canvas, String.format(Locale.US, "level %d - %d dribbles", g.level + 1, r.count), cx, h * 0.18f + 52 * dp, smallPaint);
            if (!r.live || (!Double.isNaN(g.lastDeadCatchT) && r.timeSec - g.lastDeadCatchT < 0.8)) {
                drawFitted(canvas, "keep dribbling!", cx, h * 0.62f, midPaint);
            }
        }
        for (StarGame.Hand hand : r.hands) {
            canvas.drawCircle(offX + (float) hand.x * unit, offY + (float) hand.y * unit, (float) hand.radius * unit, handPaint);
        }
        drawFitted(canvas, String.format(Locale.US, "%.0f s", r.secondsLeft), w - 70 * dp, 80 * dp, midPaint);
    }

    /** A five-point star; grey while the dribble is dead (it would score nothing). */
    private void drawStar(Canvas canvas, float x, float y, float radius, boolean live) {
        starPath.reset();
        for (int i = 0; i < 10; i++) {
            double angle = -Math.PI / 2 + i * Math.PI / 5;
            float rr = (i % 2 == 0) ? radius : radius * 0.45f;
            float px = x + (float) Math.cos(angle) * rr, py = y + (float) Math.sin(angle) * rr;
            if (i == 0) starPath.moveTo(px, py);
            else starPath.lineTo(px, py);
        }
        starPath.close();
        starPaint.setColor(live ? Color.rgb(255, 214, 10) : Color.rgb(150, 150, 150));
        canvas.drawPath(starPath, starPaint);
        canvas.drawPath(starPath, starEdgePaint);
    }
```

- [ ] **Step 5: Compile and run the whole suite**

Run: `./gradlew.bat assembleDebug -q` then `./gradlew.bat testDebugUnitTest -q`
Expected: build OK, all tests pass.

- [ ] **Step 6: Commit**

```bash
git add android/app/src/main/java/com/benchwarmer/data/GameScoreStore.java android/app/src/main/java/com/benchwarmer/DribbleActivity.java android/app/src/main/java/com/benchwarmer/ui/DribbleOverlayView.java android/app/src/main/res/layout
git commit -m "Dribble screen: Timed / Free / Game mode buttons, star and hand drawing, best score"
```

---

### Task 7: Install, look at it, docs, and the developer's phone test

**Files:**
- Modify: `docs/benchmarks.md` (a "Game mode" entry after the live test), `CLAUDE.md` (progress entry before the `STOPPED HERE` marker), `README.md` (dribble section: modes)

- [ ] **Step 1: Install and smoke-test on the phone**

Run: `./gradlew.bat installDebug -q` (adb at `%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe`; use `MSYS_NO_PATHCONV=1` in Git Bash). The phone must be unlocked for the camera. Start the screen with `adb shell am start -n com.benchwarmer/.DribbleActivity`, take a screenshot (`adb exec-out screencap -p > screen.png` into the scratchpad) and LOOK at it: three mode buttons above the start row, no overlap, readable in portrait and landscape. adb taps are blocked on this phone, so button behaviour cannot be tapped through by script: say so honestly.

- [ ] **Step 2: Full unit suite**

Run `./gradlew.bat testDebugUnitTest -q`; read the XML results; report the test count and any failures.

- [ ] **Step 3: Docs**

Write the benchmarks entry with placeholders ONLY for numbers measured later by the developer (label the section "to be filled after the live test"); add the CLAUDE.md log entry (what was built, tests, what is NOT verified); update README (dribble trainer: three modes, how Game works, the best score).

- [ ] **Step 4: Commit and push**

```bash
git add docs README.md CLAUDE.md
git commit -m "Docs: dribble game modes"
git push
```

- [ ] **Step 5: Developer's live test (report back what to do)**

Tell the developer exactly: open Dribble trainer -> Game -> Play; dribble 60 s with the phone about 3 m away, both hands free; note: FPS and "pose ... ms" on the top line, whether a star put on the hand is caught within about 0.3 s (9 of 10 tries), whether the dribble count in Game mode matches Timed mode, whether the phone gets hot. Then pull `dribble_*.csv` (the `#hands` and `#star` lines) so the circle sizes and speeds can be tuned by replay.

---

## Self-review (against the spec)

- Spec modes Timed / Free / Game: Tasks 3, 5, 6. Either-hand catching: `StarGame.update` loops over all hands (Task 1 test `eitherOfTwoHandsCanCatch`). 60 s timed score round and levels every 15 s: Task 1 (`level_risesEvery15Seconds...`, `speedGrows...`). Points only while live; dead catch removes with no points and a "keep dribbling" hint: Task 1 tests + Task 6 overlay.
- Hand tracking approach A (MediaPipe lite, whole picture, every 2nd frame, GPU first, own thread, smoothing, prediction 0.1 s clamped 0.15, hold 0.3 s, mirror): Tasks 2 and 5 (`PoseEstimator.create(context, true)`, `stepPose`, `HandTracker`). Pose only in Game mode: Task 5 (`gameRound` check, `prepareGame`).
- Error handling: pose unavailable -> Game button disabled (Task 6 `modeGameButton.setEnabled`), no hand -> stars keep falling (Task 1/5), thermal fallback to every 3rd frame (Task 5 `thermalSevere`), rotation ends the round (unchanged behaviour).
- Recording `#hands` / `#star`: Task 4 and Task 5 (`recordGameEvents`, `stepPose`).
- High score in SharedPreferences: Task 6 `GameScoreStore`.
- Tests listed in the spec: StarGame fall/catch/miss/dead/levels/max stars/round end (Task 1), HandTracker visibility/hold/mirror/prediction clamp/jump (Task 2), Free round never ends (Task 3). Best-score update is exercised on the phone (Android class, no unit test; stated honestly in Task 6).
- Out of scope respected: no lives, no Room, no obstacles, no sound.
- Type check: `StarGame.Hand(x, y, radius)`, `StarGame.Snapshot` fields, `HandTracker.hands(t)` returning `List<StarGame.Hand>`, `DribbleRound.elapsed(nowSec)` and `FrameResult.elapsedSec` are used consistently across tasks 1-6.
