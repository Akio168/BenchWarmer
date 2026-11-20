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
}
