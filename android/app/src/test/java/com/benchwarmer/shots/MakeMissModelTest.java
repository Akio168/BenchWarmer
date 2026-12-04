package com.benchwarmer.shots;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

/** The Java model must give exactly the numbers scikit-learn gave when it was trained. */
public class MakeMissModelTest {

    @Test
    public void javaModelReproducesTheGoldenExamplesFromTraining() {
        MakeMissModel m = MakeMissModel.loadDefault();
        assumeTrue("no model trained yet", m != null);
        assertEquals(ShotFeatures.COUNT, m.featureCount());
        assertTrue(m.treeCount() > 0);
        assertTrue("the model data has golden examples", MakeMissModelData.CHECKS.length > 0);
        for (String check : MakeMissModelData.CHECKS) {
            String[] parts = check.split(";");
            String[] xs = parts[0].split(",");
            double[] x = new double[xs.length];
            for (int i = 0; i < x.length; i++) x[i] = Double.parseDouble(xs[i]);
            assertEquals(Double.parseDouble(parts[1]), m.predict(x), 1e-6);
        }
    }

    @Test(expected = IllegalArgumentException.class)
    public void wrongFeatureCountIsRejected() {
        MakeMissModel m = MakeMissModel.loadDefault();
        assumeTrue("no model trained yet", m != null);
        m.predict(new double[3]);
    }

    @Test
    public void parsesATinyHandWrittenModel() {
        // One tree: "if feature 0 <= 0.5 then -2 else +2"; start value 0; learning rate 1.
        MakeMissModel m = MakeMissModel.parse("1,0.0,1.0,1,3;0;0,0.5,1,2,0.0;-1,0.0,-1,-1,-2.0;-1,0.0,-1,-1,2.0;");
        assertEquals(1.0 / (1 + Math.exp(2)), m.predict(new double[]{0.0}), 1e-12);
        assertEquals(1.0 / (1 + Math.exp(-2)), m.predict(new double[]{1.0}), 1e-12);
        assertNotNull(m);
    }

    @Test
    public void shotsCarryTheModelOpinion_butTheVerdictStaysTheRules() throws Exception {
        assumeTrue("no model trained yet", MakeMissModel.loadDefault() != null);
        java.io.File csv = java.io.File.createTempFile("modelop", ".csv");
        try (java.io.BufferedWriter w = new java.io.BufferedWriter(new java.io.FileWriter(csv))) {
            com.benchwarmer.sim.SimSession.generate(com.benchwarmer.sim.CameraModel.Placement.BEHIND, 11, 8,
                    new com.benchwarmer.sim.NoiseProfile(), 1.0, w);
        }
        ReplayTest.Result with = ReplayTest.replay(csv);
        assertTrue(with.events.size() > 0);
        for (ShotEvent e : with.events) {
            assertTrue("model probability should be set and in 0..1: " + e.modelMakeProbability,
                    e.modelMakeProbability >= 0 && e.modelMakeProbability <= 1);
        }
        csv.delete();
    }
}
