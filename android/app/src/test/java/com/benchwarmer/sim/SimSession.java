package com.benchwarmer.sim;

import com.benchwarmer.ml.Detection;
import com.benchwarmer.shots.DetectionLog;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Simulates one shooting session from one camera placement and writes it in EXACTLY the format the
 * phone's recorder produces (DetectionLog), so ReplayTest / SessionEvaluator process simulated and
 * real sessions through the same code.
 *
 * What a session contains:
 *   1.2 s with only the rim in view (so the rim tracker can lock), then N shots one after the other:
 *   the shooter holds the ball, lifts it, releases, the ball flies (3D physics), and afterwards the
 *   ball is out of sight for 2-4 s (retrieving it).
 *
 * The true result of each shot is written as a comment line:
 *   #truth,<release time>,MAKE|MISS,<kind>,<distance in m>
 * The frame times are uneven (about 13-17 frames/s), like the real app.
 */
public final class SimSession {
    private SimSession() {
    }

    /** What really happened in one simulated shot. */
    public static final class Truth {
        public final double releaseTime;
        public final boolean made;
        public final String kind;
        public final double distance;

        Truth(double releaseTime, boolean made, String kind, double distance) {
            this.releaseTime = releaseTime;
            this.made = made;
            this.kind = kind;
            this.distance = distance;
        }
    }

    /** The outcome of generating a session. */
    public static final class Result {
        public final CameraModel camera;
        public final List<Truth> truths;
        public final int frames;

        Result(CameraModel camera, List<Truth> truths, int frames) {
            this.camera = camera;
            this.truths = truths;
            this.frames = frames;
        }
    }

    private static final class Timeline {
        ShotSampler.Shot shot;
        ShotPhysics.Flight flight;
        V3 held;
        double start, liftStart, release, flightEnd, end;
    }

    /** Called for every simulated frame with the truth (ball, shooter) and what the fake detector returned. */
    public interface FrameListener {
        void onFrame(double t, List<Detection> detections, V3 ball, V3 shooter, CameraModel camera);
    }

    public static Result generate(CameraModel.Placement placement, long seed, int shots, NoiseProfile noise,
                                  double skill, Writer out) throws IOException {
        return generate(placement, seed, shots, noise, skill, out, null, -1);
    }

    /**
     * @param listener   gets every frame (may be null)
     * @param bystanders how many other people stand about on the court (they wander slowly); with -1 NO person
     *                   boxes are produced at all (the default for the plain overload). With 0 or more, the shooter
     *                   and the bystanders are detected as "person" (class 2 in the CSV).
     */
    public static Result generate(CameraModel.Placement placement, long seed, int shots, NoiseProfile noise,
                                  double skill, Writer out, FrameListener listener, int bystanders) throws IOException {
        Random rnd = new Random(seed);
        CameraModel cam = CameraModel.random(placement, rnd);
        Random personRnd = new Random(seed * 17 + 3);                 // separate stream: persons change nothing else
        DetectorModel detector = new DetectorModel(cam, noise, new Random(rnd.nextLong()), personRnd);
        List<V3> others = new ArrayList<>();
        for (int i = 0; i < Math.max(0, bystanders); i++) {
            others.add(new V3(-6 + 12 * personRnd.nextDouble(), 2 + 8 * personRnd.nextDouble(), 0));
        }
        DetectionLog log = new DetectionLog(out, cam.width, cam.height, "sim", placement.tag());

        // Plan all shots on a time line.
        double t0 = 4000 + 3000 * rnd.nextDouble();
        double cursor = t0 + 1.2;
        List<Timeline> plan = new ArrayList<>();
        for (int i = 0; i < shots; i++) {
            Timeline tl = new Timeline();
            tl.shot = ShotSampler.sample(rnd, skill);
            tl.flight = ShotPhysics.simulate(tl.shot.release, tl.shot.velocity, rnd);
            V3 toRim = new V3(-tl.shot.shooter.x, -tl.shot.shooter.y, 0).unit();
            tl.held = new V3(tl.shot.shooter.x + 0.35 * toRim.x, tl.shot.shooter.y + 0.35 * toRim.y,
                    1.35 - Court.RIM_HEIGHT);                                   // ball at the chest, in front of the body
            tl.start = cursor;
            tl.liftStart = tl.start + 0.8 + 0.8 * rnd.nextDouble();
            tl.release = tl.liftStart + 0.30;
            tl.flightEnd = tl.release + tl.flight.duration();
            tl.end = tl.flightEnd + 2.2 + 1.8 * rnd.nextDouble();
            cursor = tl.end;
            plan.add(tl);
        }

        // Walk through the frames.
        List<Truth> truths = new ArrayList<>();
        boolean[] truthWritten = new boolean[plan.size()];
        V3 prevBall = null;
        int idx = 0, frames = 0;
        double t = t0;
        while (t < cursor) {
            while (idx < plan.size() && t >= plan.get(idx).end) idx++;
            V3 ball = null, shooter = null;
            if (idx < plan.size() && t >= plan.get(idx).start) {
                Timeline tl = plan.get(idx);
                shooter = tl.shot.shooter;
                ball = ballAt(tl, t);
                if (!truthWritten[idx] && t >= tl.release) {
                    truthWritten[idx] = true;
                    Truth tr = new Truth(tl.release, tl.flight.made, tl.shot.kind, tl.shot.distance);
                    truths.add(tr);
                    out.write(String.format(Locale.US, "#truth,%.3f,%s,%s,%.2f\n", tr.releaseTime,
                            tr.made ? "MAKE" : "MISS", tr.kind, tr.distance));
                }
            }
            List<Detection> dets = detector.detect(ball, prevBall, shooter);
            // For the person boxes the shooter WALKS to the next spot while the ball is being retrieved
            // (nobody teleports): over the last 70 % of the time between the end of the flight and the next shot.
            V3 personShooter = shooter;
            if (shooter != null && idx + 1 < plan.size() && t >= plan.get(idx).flightEnd) {
                Timeline cur = plan.get(idx), next = plan.get(idx + 1);
                double gone = cur.end - cur.flightEnd;
                double f = Math.max(0, Math.min(1, (t - cur.flightEnd - 0.3 * gone) / (0.7 * gone)));
                f = f * f * (3 - 2 * f);
                personShooter = new V3(shooter.x + f * (next.shot.shooter.x - shooter.x),
                        shooter.y + f * (next.shot.shooter.y - shooter.y), 0);
            }
            if (bystanders >= 0) {
                for (int i = 0; i < others.size(); i++) {                // bystanders wander slowly
                    V3 o = others.get(i);
                    others.set(i, new V3(Math.max(-7, Math.min(7, o.x + 0.02 * personRnd.nextGaussian())),
                            Math.max(1, Math.min(11, o.y + 0.02 * personRnd.nextGaussian())), 0));
                }
                dets.addAll(detector.persons(personShooter, others));
            }
            log.frame(t, dets, false);
            if (listener != null) listener.onFrame(t, dets, ball, personShooter, cam);
            frames++;
            prevBall = ball;
            t += (1 / 15.0) * (1 + 0.15 * (2 * rnd.nextDouble() - 1));
        }
        out.flush();
        return new Result(cam, truths, frames);
    }

    /** Where the ball is at time t within one shot (null once it has left the scene). */
    private static V3 ballAt(Timeline tl, double t) {
        if (t < tl.liftStart) return tl.held;
        if (t < tl.release) {
            double f = (t - tl.liftStart) / 0.30;
            f = f * f * (3 - 2 * f);                                          // smooth start and stop
            V3 r = tl.shot.release;
            return tl.held.add(r.sub(tl.held).mul(f));
        }
        return tl.flight.at(t - tl.release);
    }
}
