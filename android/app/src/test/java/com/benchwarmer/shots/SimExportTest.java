package com.benchwarmer.shots;

import static org.junit.Assume.assumeTrue;

import com.benchwarmer.sim.CameraModel;
import com.benchwarmer.sim.NoiseProfile;
import com.benchwarmer.sim.SimSession;

import org.junit.Test;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/**
 * Writes simulated sessions (phone CSV format + #truth lines) to a folder, for training the make/miss
 * model in Colab. Does nothing unless -Dsim.out is given:
 *   gradlew testDebugUnitTest --tests *SimExportTest -Dsim.out=C:/path/ml/data/sim -Dsim.sessions=50 -Dsim.shots=60
 * Don't write into test_videos/detections: ReplayTest scans that folder on every run.
 */
public class SimExportTest {

    @Test
    public void exportSessions() throws IOException {
        String dir = System.getProperty("sim.out", "");
        assumeTrue("set -Dsim.out=<folder> to export simulated sessions", !dir.isEmpty());
        int sessions = Integer.getInteger("sim.sessions", 20);
        int shots = Integer.getInteger("sim.shots", 60);
        long seedBase = Long.getLong("sim.seed", 50_000L);
        File folder = new File(dir);
        folder.mkdirs();
        for (CameraModel.Placement p : CameraModel.Placement.values()) {
            for (int s = 0; s < sessions; s++) {
                double skill = 0.7 + 1.1 * (s % 10) / 9.0;          // cycle through good ... beginner
                File csv = new File(folder, String.format("sim_%s_%04d.csv", p.tag(), s));
                try (BufferedWriter w = new BufferedWriter(new FileWriter(csv))) {
                    SimSession.generate(p, seedBase + 1000L * p.ordinal() + s, shots, new NoiseProfile(), skill, w);
                }
            }
        }
        System.out.println("wrote " + 3 * sessions + " simulated sessions to " + folder.getAbsolutePath());
    }
}
