package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.ml.Detection;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The session recorder's CSV must replay to exactly what the app decided live. */
public class DetectionLogTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();   // JUnit makes (and deletes) a temp folder

    @Test
    public void recordedSession_replaysToTheSameShots() throws IOException {
        // A make, then a pause, then a miss; the ball is invisible in some frames (gaps must survive
        // the round trip as empty frames) and the camera "moves" in the middle of the pause.
        BallPathSim make = new BallPathSim(150, 380).shotThrough(100, BallPathSim.RIM_CX, BallPathSim.RIM_LINE, 0.6);
        BallPathSim miss = new BallPathSim(150, 380).shotThrough(110, 375, BallPathSim.RIM_LINE, 0.6);
        make.dropRandom(0.2, 7);
        List<double[]> frames = new ArrayList<>();             // t, x, y, visible, moving
        double t = 0;
        for (BallPathSim.Frame f : make.frames) frames.add(new double[]{t += BallPathSim.DT, f.x, f.y, f.visible ? 1 : 0, 0});
        for (int i = 0; i < 30; i++) frames.add(new double[]{t += BallPathSim.DT, 0, 0, 0, i >= 10 && i < 15 ? 1 : 0});
        for (BallPathSim.Frame f : miss.frames) frames.add(new double[]{t += BallPathSim.DT, f.x, f.y, f.visible ? 1 : 0, 0});

        File csv = tmp.newFile("session_test.csv");
        ShotSession live = new ShotSession();
        List<ShotEvent> liveShots = new ArrayList<>();
        try (DetectionLog log = new DetectionLog(new BufferedWriter(new FileWriter(csv)), 640, 480, "test.tflite")) {
            for (double[] fr : frames) {
                List<Detection> dets = new ArrayList<>();
                dets.add(BallPathSim.RIM);
                if (fr[3] == 1 && fr[2] < 480) dets.add(BallPathSim.ball(fr[1], fr[2], 0.8f));
                dets.add(new Detection(2, "person", 0.9f, 100, 300, 160, 470));   // ignored by the replay
                boolean moving = fr[4] == 1;
                log.frame(fr[0], dets, moving);
                ShotEvent e = live.update(fr[0], dets, moving);
                if (e != null) {
                    liveShots.add(e);
                    log.shot(e);
                }
            }
        }
        assertEquals("live result " + liveShots, 2, liveShots.size());

        ReplayTest.Result replayed = ReplayTest.replay(csv);
        assertEquals(frames.size(), replayed.frames);          // every frame came back, empty ones too
        assertEquals(liveShots.toString(), replayed.events.toString());
    }

    @Test
    public void writesCameraTag_shotAndLabelLines() throws IOException {
        StringWriter sw = new StringWriter();
        DetectionLog log = new DetectionLog(sw, 1280, 960, "m.tflite", CameraPosition.SIDELINE.tag());
        log.shot(new ShotEvent(true, 13.5, 14.2, "dropped through the rim"));
        log.label(13.5, DetectionLog.Label.MISS);
        String[] lines = sw.toString().split("\n");
        assertEquals("#source=phone,width=1280,height=960,model=m.tflite,camera=sideline", lines[0]);
        assertEquals("#shot,13.500,14.200,MAKE,dropped through the rim", lines[2]);
        assertEquals("#label,13.500,MISS", lines[3]);
    }

    @Test
    public void shotLine_carriesBothModelProbabilities_oldFormatUnchanged() throws IOException {
        StringWriter sw = new StringWriter();
        DetectionLog log = new DetectionLog(sw, 640, 480, "m.tflite", CameraPosition.SIDELINE.tag());
        log.shot(new ShotEvent(true, 1.0, 2.0, "r", 0.1, 0.3));
        log.shot(new ShotEvent(false, 3.0, 4.0, "r", 0.2));
        String[] lines = sw.toString().split("\n");
        assertEquals("#shot,1.000,2.000,MAKE,r,model=0.100,model2=0.300", lines[2]);
        assertEquals("#shot,3.000,4.000,MISS,r,model=0.200", lines[3]);
    }

    @Test
    public void cameraPosition_cyclesAndParses() {
        assertEquals(CameraPosition.SIDELINE, CameraPosition.BEHIND.next());
        assertEquals(CameraPosition.CENTER, CameraPosition.SIDELINE.next());
        assertEquals(CameraPosition.BEHIND, CameraPosition.CENTER.next());
        assertEquals(CameraPosition.CENTER, CameraPosition.fromTag("center"));
        assertEquals(CameraPosition.BEHIND, CameraPosition.fromTag("garbage"));
        assertEquals(CameraPosition.BEHIND, CameraPosition.fromTag(null));
    }

    @Test
    public void writesHeaderMarkerAndOnlyKnownClasses() throws IOException {
        StringWriter sw = new StringWriter();
        DetectionLog log = new DetectionLog(sw, 640, 480, "m.tflite");
        log.frame(1.5, Arrays.asList(
                new Detection(0, "ball", 0.8f, 1, 2, 3, 4),
                new Detection(5, "car", 0.9f, 1, 2, 3, 4)), true);
        String[] lines = sw.toString().split("\n");
        assertEquals("#source=phone,width=640,height=480,model=m.tflite,camera=unknown", lines[0]);
        assertEquals("0,1.500,-1,0,0,0,0,0,1", lines[2]);
        assertEquals("0,1.500,0,0.8000,1.0,2.0,3.0,4.0", lines[3]);
        assertEquals(4, lines.length);                         // "car" is not written
        assertTrue(log.frames() == 1);
    }
}
