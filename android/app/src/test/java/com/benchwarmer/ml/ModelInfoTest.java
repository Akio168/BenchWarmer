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
    public void defaultsTo320() {
        assertEquals(320, ModelInfo.inputSizeFromFileName("detector.tflite"));
        assertEquals(320, ModelInfo.inputSizeFromFileName("yolo11n_int8.tflite"));
    }
}
