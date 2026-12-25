package com.benchwarmer.shots;

import static com.benchwarmer.shots.BallPathSim.RIM;
import static com.benchwarmer.shots.BallPathSim.RIM_CX;
import static com.benchwarmer.shots.BallPathSim.RIM_LINE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** A ball that looks much wider than the rim is close to the camera (held or dribbled), not at the basket (2026-12-25). */
public class BallSizeTest {

    /** A shot through the rim, with the ball drawn {@code ballPerRim} rim widths wide. Returns the counted events. */
    private static List<ShotEvent> run(double ballPerRim, CameraPosition camera, int[] dropped) {
        ShotSession s = new ShotSession();
        s.setCameraPosition(camera);
        float h = (float) (ballPerRim * RIM.width() / 2);
        List<ShotEvent> events = new ArrayList<>();
        for (BallPathSim.Frame f : new BallPathSim(150, 380).hold(1.0).shotThrough(100, RIM_CX, RIM_LINE, 0.5).frames) {
            List<Detection> d = new ArrayList<>();
            d.add(RIM);
            if (f.visible && f.y < 480) {
                d.add(new Detection(0, "ball", 0.8f, (float) f.x - h, (float) f.y - h, (float) f.x + h, (float) f.y + h));
            }
            ShotEvent e = s.update(f.t, d);
            if (e != null) events.add(e);
            if (s.takeDropped() != null) dropped[0]++;
        }
        return events;
    }

    @Test
    public void aBallSmallerThanTheRimIsCounted() {
        int[] dropped = {0};
        assertEquals(1, run(0.7, CameraPosition.SIDELINE, dropped).size());
        assertEquals(0, dropped[0]);
    }

    @Test
    public void aBallMuchWiderThanTheRimIsNotAShot() {
        for (CameraPosition camera : CameraPosition.values()) {
            int[] dropped = {0};
            List<ShotEvent> events = run(2.3, camera, dropped);
            assertEquals(camera + " counted " + events, 0, events.size());
            assertTrue(camera + ": the attempt is reported as dropped", dropped[0] >= 1);
        }
    }
}
