package com.benchwarmer.ml;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads facts about a model from its file name. Our export notebook names files like
 * {@code yolo26n_320_int8.tflite}: model, input size, quantization.
 *
 * Plain Java, no Android imports → tested in ModelInfoTest.
 */
public final class ModelInfo {

    public static final int DEFAULT_INPUT_SIZE = 320;

    // "_" then 3 digits then "_" or "." - e.g. "_320_" or "_256.". A regular expression ("regex")
    // is a small pattern language for matching text.
    private static final Pattern SIZE = Pattern.compile("_(\\d{3})[_.]");

    private ModelInfo() {
    }

    /** Input size encoded in the file name, or 320 if there is none. */
    public static int inputSizeFromFileName(String fileName) {
        Matcher m = SIZE.matcher(fileName);
        return m.find() ? Integer.parseInt(m.group(1)) : DEFAULT_INPUT_SIZE;
    }
}
