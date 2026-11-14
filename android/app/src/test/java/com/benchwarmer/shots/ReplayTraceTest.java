package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.BallTracker;
import com.benchwarmer.tracking.RimTracker;
import com.benchwarmer.tracking.TrackPoint;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/**
 * Debugging aid: prints a frame-by-frame trace of one replay video between two times.
 * Set the system properties replay.video / replay.from / replay.to, e.g.
 *   gradlew testDebugUnitTest --tests com.benchwarmer.shots.ReplayTraceTest
 *       -Dreplay.video=chonyy_two_score_two_miss -Dreplay.from=4 -Dreplay.to=8
 * (Gradle passes them through; see android/app/build.gradle.kts). Skipped when not set.
 */
public class ReplayTraceTest {

    @Test
    public void trace() throws IOException {
        String video = System.getProperty("replay.video", "");
        assumeTrue("set -Dreplay.video to trace a video", !video.isEmpty());
        double from = Double.parseDouble(System.getProperty("replay.from", "0"));
        double to = Double.parseDouble(System.getProperty("replay.to", "1e9"));
        File csv = new File(ReplayTest.DETECTIONS_DIR, video + ".csv");
        assumeTrue(csv.exists());

        RimTracker rimTracker = new RimTracker();
        BallTracker ballTracker = new BallTracker();
        ShotDetector detector = new ShotDetector();
        StringBuilder out = new StringBuilder("\n=== trace " + video + "\n");
        for (ReplayTest.Frame f : ReplayTest.allProcessedFrames(csv, ReplayTest.readDetections(csv))) {
            Detection rim = rimTracker.update(f.rims);
            TrackPoint ball = ballTracker.update(f.t, f.balls);
            ShotDetector.Phase before = detector.phase();
            ShotEvent e = detector.update(f.t, ball, rimTracker.isLocked() ? rim : null);
            if (f.t < from || f.t > to) continue;
            StringBuilder dets = new StringBuilder();
            for (Detection d : f.balls) {
                dets.append(String.format(Locale.US, " ball(%.0f,%.0f %.2f)", (d.left + d.right) / 2, (d.top + d.bottom) / 2, d.score));
            }
            out.append(String.format(Locale.US, "t=%6.2f%s | track %s | rim %s | %s->%s %s%n",
                    f.t, dets, ball == null ? "-" : String.format(Locale.US, "(%.0f,%.0f)v(%.0f,%.0f)%s",
                            ball.x, ball.y, ball.vx, ball.vy, ball.measured ? "" : "p"),
                    rim == null ? "-" : String.format(Locale.US, "[%.0f,%.0f,%.0f,%.0f]%s",
                            rim.left, rim.top, rim.right, rim.bottom, rimTracker.isLocked() ? "" : "?"),
                    before, detector.phase(), e == null ? "" : e));
        }
        System.out.println(out);
    }
}
