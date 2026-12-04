package com.benchwarmer.sim;

import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.tracking.CropPlanner;
import com.benchwarmer.tracking.ShooterTracker;
import com.benchwarmer.tracking.TrackPoint;

import org.junit.Test;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How well does ShooterTracker follow the TRUE shooter in simulated sessions, per camera placement and
 * with 0, 1 or 2 bystanders on the court? The truth is the shooter's real position projected into the picture.
 * Also checks that the crop given to the pose model contains the shooter.
 * Run bigger with -Dsim.sessions=20 -Dsim.shots=40. Mostly a report; only loose sanity checks are asserted.
 */
public class ShooterTrackingReportTest {

    private static final class Counts {
        int present, output, right, wrong, cropped;
        ShooterTracker tracker = new ShooterTracker();
        int switches;
    }

    static double iou(double[] a, Detection b) {
        double l = Math.max(a[0], b.left), t = Math.max(a[1], b.top), r = Math.min(a[2], b.right), bt = Math.min(a[3], b.bottom);
        double inter = Math.max(0, r - l) * Math.max(0, bt - t);
        double union = (a[2] - a[0]) * (a[3] - a[1]) + b.width() * b.height() - inter;
        return union <= 0 ? 0 : inter / union;
    }

    private static Counts run(CameraModel.Placement p, int bystanders, int sessions, int shots) throws IOException {
        Counts c = new Counts();
        for (int s = 0; s < sessions; s++) {
            final ShooterTracker tracker = new ShooterTracker();
            final CropPlanner crops = new CropPlanner();
            final com.benchwarmer.tracking.BallTracker ballTracker = new com.benchwarmer.tracking.BallTracker();
            SimSession.generate(p, 1000L * (p.ordinal() + 1) + s, shots, new NoiseProfile(), 1.0, new StringWriter(),
                    (t, dets, ball, shooter, cam) -> {
                        List<Detection> persons = new ArrayList<>(), balls = new ArrayList<>();
                        for (Detection d : dets) {
                            if ("person".equals(d.label)) persons.add(d);
                            else if ("ball".equals(d.label)) balls.add(d);
                        }
                        TrackPoint ballPt = ballTracker.update(t, balls);          // the real ball tracker: gives the ball's speed
                        Detection out = tracker.update(t, persons, ballPt);
                        double[] truth = shooter == null ? null : cam.personBox(shooter);
                        if (truth == null) return;
                        double tcx = (truth[0] + truth[2]) / 2, tcy = (truth[1] + truth[3]) / 2;
                        if (tcx < 0 || tcx > cam.width || tcy < 0 || tcy > cam.height) return;      // not in the picture: nothing to find
                        c.present++;
                        if (out == null) return;
                        c.output++;
                        if (iou(truth, out) >= 0.4) c.right++;
                        else c.wrong++;
                        CropPlanner.Crop crop = crops.plan(out, cam.width, cam.height);
                        double cx = (truth[0] + truth[2]) / 2, cy = (truth[1] + truth[3]) / 2;
                        if (cx >= crop.x && cx <= crop.x + crop.w && cy >= crop.y && cy <= crop.y + crop.h) c.cropped++;
                    }, bystanders);
            c.switches += tracker.switchCount();
        }
        return c;
    }

    @Test
    public void followsTheShooter() throws IOException {
        int sessions = Integer.getInteger("sim.sessions", 4);
        int shots = Integer.getInteger("sim.shots", 20);
        StringBuilder out = new StringBuilder(String.format(Locale.US, "%n=== Shooter tracking (%d sessions x %d shots per row) ===%n"
                + "columns: shooter box output | of those on the TRUE shooter (IoU >= 0.4) | crop centre on the shooter | shooter changes%n", sessions, shots));
        List<String> alone = new ArrayList<>(), failures = new ArrayList<>();
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            for (int bystanders = 0; bystanders <= 2; bystanders++) {
                Counts c = run(p, bystanders, sessions, shots);
                out.append(String.format(Locale.US, "%-9s %d bystander%s: output %5.1f%% | on the shooter %5.1f%% | in crop %5.1f%% | changes %d (shots %d)%n",
                        p.tag(), bystanders, bystanders == 1 ? " " : "s", 100.0 * c.output / c.present,
                        100.0 * c.right / Math.max(1, c.output), 100.0 * c.cropped / Math.max(1, c.output), c.switches, sessions * shots));
                if (bystanders == 0) alone.add(p + ": " + c.right + " of " + c.present);
                if (bystanders == 0 && c.right <= 0.7 * c.present) failures.add(p + " alone on court: on the shooter in only " + c.right + " of " + c.present + " frames");
            }
        }
        System.out.println(out);
        assertTrue(failures.toString(), failures.isEmpty());
    }
}
