package com.benchwarmer.ml;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ModelInfoTest {

    @Test
    public void readsInputSizeFromName() {
        assertEquals(320, ModelInfo.inputSizeFromFileName("yolo26n_320_int8.tflite"));
        assertEquals(256, ModelInfo.inputSizeFromFileName("yolo26n_256_int8.tflite"));
        assertEquals(416, ModelInfo.inputSizeFromFileName("detector_416.tflite"));
    }

    @Test
    public void ballRimModelsGetBallRimLabels() {
        assertEquals("ball", ModelInfo.labelsForFileName("yolo26n_320_ballrim_v1_int8.tflite")[0]);
        assertEquals("rim", ModelInfo.labelsForFileName("yolo26n_256_ballrim_v1_int8.tflite")[1]);
        assertEquals("person", ModelInfo.labelsForFileName("yolo26n_320_int8.tflite")[0]); // COCO
        String[] v2 = ModelInfo.labelsForFileName("yolo26n_320_ballrimperson_v2_int8.tflite");
        assertEquals(3, v2.length);
        assertEquals("person", v2[2]);
        assertEquals(2, ModelInfo.labelsForFileName("yolo26n_320_ballrim_v1_int8.tflite").length);
        assertEquals(256, ModelInfo.inputSizeFromFileName("yolo26n_256_ballrim_v1_int8.tflite"));
    }

    @Test
    public void defaultsTo320() {
        assertEquals(320, ModelInfo.inputSizeFromFileName("detector.tflite"));
        assertEquals(320, ModelInfo.inputSizeFromFileName("yolo11n_int8.tflite"));
    }

    private static final String V1 = "yolo26n_320_ballrim_v1_int8.tflite";
    private static final String DRIBBLE = "yolo26n_320_ballrim_dribble_v1_int8.tflite";

    @Test
    public void dribbleModelKeepsBallRimLabelsAndSize() {
        assertEquals(2, ModelInfo.labelsForFileName(DRIBBLE).length);
        assertEquals("ball", ModelInfo.labelsForFileName(DRIBBLE)[0]);
        assertEquals(320, ModelInfo.inputSizeFromFileName(DRIBBLE));
    }

    @Test
    public void dribbleScreenPrefersTheDribbleModelThenV1ThenV2ThenStock() {
        assertEquals(4, ModelInfo.dribbleModelRank(DRIBBLE));
        assertEquals(3, ModelInfo.dribbleModelRank(V1));
        assertEquals(2, ModelInfo.dribbleModelRank("yolo26n_320_ballrimperson_v2_int8.tflite"));
        assertEquals(1, ModelInfo.dribbleModelRank("yolo26n_320_int8.tflite"));
        org.junit.Assert.assertTrue(ModelInfo.dribbleModelRank(DRIBBLE) > ModelInfo.dribbleModelRank(V1));
    }

    @Test
    public void dribbleScreenIgnoresPoseOtherSizesAndNonModels() {
        assertEquals(0, ModelInfo.dribbleModelRank("yolo26n_256_pose_int8.tflite"));
        assertEquals(0, ModelInfo.dribbleModelRank("yolo26n_256_ballrim_v1_int8.tflite"));
        assertEquals(0, ModelInfo.dribbleModelRank("yolo26n_256_ballrim_dribble_v1_int8.tflite"));
        assertEquals(0, ModelInfo.dribbleModelRank("pose_landmarker_lite.task"));
        assertEquals(0, ModelInfo.dribbleModelRank("yolo11n_320_fp32.tflite"));
    }

    @Test
    public void shotTrackerNeverSeesTheDribbleOrPoseModels() {
        org.junit.Assert.assertTrue(ModelInfo.isShotDetectorCandidate(V1));
        org.junit.Assert.assertTrue(ModelInfo.isShotDetectorCandidate("yolo26n_256_ballrimperson_v2_int8.tflite"));
        org.junit.Assert.assertTrue(ModelInfo.isShotDetectorCandidate("yolo26n_320_int8.tflite"));
        org.junit.Assert.assertFalse(ModelInfo.isShotDetectorCandidate(DRIBBLE));
        org.junit.Assert.assertFalse(ModelInfo.isShotDetectorCandidate("yolo26n_256_pose_int8.tflite"));
        org.junit.Assert.assertFalse(ModelInfo.isShotDetectorCandidate("pose_landmarker_lite.task"));
    }

    @Test
    public void settingsMenuOffersOnlyOurBallRim320Detectors() {
        org.junit.Assert.assertTrue(ModelInfo.isMenuDetector("yolo26n_320_ballrim_court_v4_int8.tflite"));
        org.junit.Assert.assertTrue(ModelInfo.isMenuDetector("yolo26n_320_ballrim_v1_int8.tflite"));
        String[] hidden = {"yolo26n_256_ballrim_v1_int8.tflite", "yolo26n_256_ballrimperson_v2_int8.tflite",
                "yolo26n_320_ballrimperson_v2_int8.tflite", "yolo26n_320_ballrim_dribble_v1_int8.tflite",
                "yolo26n_320_int8.tflite", "yolo11n_320_fp32.tflite"};
        for (String name : hidden) org.junit.Assert.assertFalse(name, ModelInfo.isMenuDetector(name));
    }
}
