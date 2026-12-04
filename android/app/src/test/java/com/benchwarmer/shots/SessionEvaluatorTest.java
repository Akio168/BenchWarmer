package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.benchwarmer.sim.CameraModel;
import com.benchwarmer.sim.NoiseProfile;
import com.benchwarmer.sim.SimSession;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/** The simulator's CSV must read back through the same replay code as a real phone recording. */
public class SessionEvaluatorTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void simulatedSession_hasHeaderCameraTag_truthLines_andReplaysAllFrames() throws IOException {
        File csv = tmp.newFile("sim.csv");
        SimSession.Result gen;
        try (BufferedWriter w = new BufferedWriter(new FileWriter(csv))) {
            gen = SimSession.generate(CameraModel.Placement.SIDELINE, 5, 12, new NoiseProfile(), 1.0, w);
        }
        assertEquals("sideline", ReplayTest.headerValue(csv, "camera"));
        assertEquals("phone", ReplayTest.headerValue(csv, "source"));
        assertEquals("640", ReplayTest.headerValue(csv, "width"));
        assertEquals(12, gen.truths.size());
        assertEquals(12, SessionEvaluator.readTruth(csv).size());
        assertEquals(gen.frames, ReplayTest.replay(csv).frames);          // every frame, also the empty ones
        SessionEvaluator.Report rep = SessionEvaluator.evaluate(csv);
        assertEquals("sideline", rep.camera);
        assertEquals(12, rep.truthShots);
        assertEquals(rep.detected, rep.makeAsMake + rep.makeAsMiss + rep.missAsMiss + rep.missAsMake);
    }

    @Test
    public void centerIsSimulatedAt1280Wide() throws IOException {
        File csv = tmp.newFile("center.csv");
        try (BufferedWriter w = new BufferedWriter(new FileWriter(csv))) {
            SimSession.generate(CameraModel.Placement.CENTER, 9, 3, new NoiseProfile(), 1.0, w);
        }
        assertEquals("1280", ReplayTest.headerValue(csv, "width"));
    }

    @Test
    public void sameSeedGivesTheSameFile() throws IOException {
        File a = tmp.newFile("a.csv"), b = tmp.newFile("b.csv");
        for (File f : new File[]{a, b}) {
            try (BufferedWriter w = new BufferedWriter(new FileWriter(f))) {
                SimSession.generate(CameraModel.Placement.BEHIND, 77, 4, new NoiseProfile(), 1.0, w);
            }
        }
        assertEquals(new String(Files.readAllBytes(a.toPath()), StandardCharsets.UTF_8),
                new String(Files.readAllBytes(b.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    public void realSession_truthIsTheAppVerdict_correctedByUserLabels() throws IOException {
        File csv = tmp.newFile("real.csv");
        Files.write(csv.toPath(), String.join("\n",
                "#source=phone,width=640,height=480,model=m,camera=behind",
                "frame,t,cls,score,x1,y1,x2,y2,moving",
                "#shot,10.000,11.000,MAKE,dropped through the rim",
                "#shot,20.000,21.000,MISS,timeout",
                "#shot,30.000,31.000,MAKE,dropped through the rim",
                "#shot,40.000,41.000,MISS,timeout",
                "#label,20.000,MAKE",          // the user fixed shot 2 (really a make)
                "#label,30.000,NOSHOT",        // shot 3 was not a shot
                "#label,40.000,MAKE",          // the user flipped shot 4 ...
                "#label,40.000,MISS",          // ... and flipped it back: the LAST label wins
                "").getBytes(StandardCharsets.UTF_8));
        List<SessionEvaluator.Truth> t = SessionEvaluator.readTruth(csv);
        assertEquals(3, t.size());                       // the NOSHOT is gone
        assertTrue(t.get(0).made);                       // app verdict kept
        assertTrue(t.get(1).made);                       // corrected to MAKE
        assertFalse(t.get(2).made);                      // last label wins
    }
}
