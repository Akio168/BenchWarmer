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

    /** Our own v1 detector's classes (order fixed by ml/notebooks/01_dataset: 0 = ball, 1 = rim). */
    public static final String[] BALL_RIM_LABELS = {"ball", "rim"};

    /** Our own v2 detector's classes: 0 = ball, 1 = rim, 2 = person. */
    public static final String[] BALL_RIM_PERSON_LABELS = {"ball", "rim", "person"};

    /**
     * Class names for a model file, from its name:
     *   ...ballrimperson... (v2, e.g. yolo26n_320_ballrimperson_v2_int8.tflite) → ball, rim, person
     *   ...ballrim...       (v1, e.g. yolo26n_320_ballrim_v1_int8.tflite)       → ball, rim
     *   anything else       → stock COCO model (80 classes)
     * The longer name is checked first because "ballrimperson" also contains "ballrim".
     */
    public static String[] labelsForFileName(String fileName) {
        if (fileName.contains("ballrimperson")) return BALL_RIM_PERSON_LABELS;
        if (fileName.contains("ballrim")) return BALL_RIM_LABELS;
        return CocoLabels.NAMES;
    }

    /**
     * Is this file offered by the Detector button in Settings? Only our own 320 ball+rim detectors (the newest one and the
     * older one to fall back to). Everything else in assets/ is for benchmarks, the person detector or the dribble screen.
     */
    public static boolean isMenuDetector(String fileName) {
        return fileName.contains("_320_ballrim_") && isShotDetectorCandidate(fileName);
    }

    /** True for the dribble-only ball detector (e.g. yolo26n_320_ballrim_dribble_v1_int8.tflite, notebook 11). */
    public static boolean isDribbleModel(String fileName) {
        return fileName.contains("_dribble_");
    }

    /**
     * Can the SHOT tracker use this asset as its ball/rim detector? Pose models and the dribble-only detector are excluded:
     * the dribble model was trained on close, blurred front-camera balls and is not checked against shots.
     */
    public static boolean isShotDetectorCandidate(String fileName) {
        return fileName.endsWith(".tflite") && !fileName.contains("_pose_") && !isDribbleModel(fileName);
    }

    /**
     * How much the DRIBBLE screen likes a model file (0 = cannot use, higher = better):
     * 4 = our dribble-only detector (320), 3 = v1 ball+rim (320), 2 = v2 ball+rim+person (320), 1 = stock COCO 320, 0 = anything else.
     */
    public static int dribbleModelRank(String fileName) {
        if (!fileName.endsWith(".tflite") || fileName.contains("_pose_")) return 0;
        boolean is320 = fileName.contains("_320_");
        if (isDribbleModel(fileName) && fileName.contains("ballrim") && is320) return 4;
        if (isDribbleModel(fileName)) return 0;                                 // a dribble model at another size: not supported
        if (fileName.contains("ballrim") && !fileName.contains("ballrimperson") && is320) return 3;
        if (fileName.contains("ballrimperson") && is320) return 2;
        if (fileName.contains("yolo26n_320_int8")) return 1;
        return 0;
    }

    /** Input size encoded in the file name, or 320 if there is none. */
    public static int inputSizeFromFileName(String fileName) {
        Matcher m = SIZE.matcher(fileName);
        return m.find() ? Integer.parseInt(m.group(1)) : DEFAULT_INPUT_SIZE;
    }
}
