package com.benchwarmer.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.util.Log;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.TensorBuffer;

import com.benchwarmer.camera.FrameConverter;

import java.util.List;

/**
 * Runs a YOLO .tflite model from assets/ with LiteRT and returns {@link Detection}s.
 *
 * Steps per frame:
 *   1. preprocess: letterbox the camera Bitmap into a 320×320 Bitmap, then copy its pixels into
 *      a float array of R,G,B values in 0..1 (layout: see CHANNELS_FIRST / ImageTensor).
 *   2. inference: LiteRT runs the model on GPU or CPU.
 *   3. postprocess: {@link YoloOutputParser} turns the output numbers into boxes.
 *
 * Not thread-safe: create, use and close it on the same background thread.
 * "AutoCloseable" means it holds native (C++) memory that must be released with close().
 */
public final class YoloDetector implements AutoCloseable {

    private static final String TAG = "YoloDetector";

    /**
     * Input layout of our .tflite files. Current Ultralytics LiteRT exports are NCHW
     * [1, 3, 320, 320] (checked in ml/notebooks/00_export_stock_yolo.ipynb, cell 4).
     * Set to false for an older NHWC [1, 320, 320, 3] export. See {@link ImageTensor}.
     */
    static final boolean CHANNELS_FIRST = true;

    /** The accelerator setups we try, best first. LiteRT throws if one can't run the model. */
    public enum Backend { GPU, CPU }

    private final CompiledModel model;
    private final List<TensorBuffer> inputs;
    private final List<TensorBuffer> outputs;
    private final int inputSize;
    private final String activeAccelerator;

    // Reused every frame so we don't create garbage (which causes stutter when collected).
    private final Bitmap inputBitmap;
    private final Canvas inputCanvas;
    private final Paint filterPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix letterboxMatrix = new Matrix();
    private final int[] pixels;
    private final float[] inputFloats;
    private Letterbox letterbox;
    private int letterboxRotation = -1;

    // Timings of the last detect() call, in milliseconds.
    private double lastPreprocessMs, lastInferenceMs, lastPostprocessMs;

    private YoloDetector(CompiledModel model, int inputSize, String activeAccelerator) throws Exception {
        this.model = model;
        this.inputSize = inputSize;
        this.activeAccelerator = activeAccelerator;
        this.inputs = model.createInputBuffers();
        this.outputs = model.createOutputBuffers();
        this.inputBitmap = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888);
        this.inputCanvas = new Canvas(inputBitmap);
        this.pixels = new int[inputSize * inputSize];
        this.inputFloats = new float[inputSize * inputSize * 3];
    }

    /**
     * Loads {@code assetName} from assets/. With Backend.GPU it tries, in order:
     * GPU only → GPU with CPU fallback for unsupported layers → CPU only.
     * {@link #getActiveAccelerator()} tells which one worked.
     */
    public static YoloDetector create(Context context, String assetName, int inputSize,
                                      Backend backend) throws Exception {
        Exception lastError = null;
        if (backend == Backend.GPU) {
            try {
                return new YoloDetector(load(context, assetName, Accelerator.GPU), inputSize, "GPU");
            } catch (Exception e) {
                Log.w(TAG, "GPU-only failed for " + assetName + ": " + e.getMessage());
                lastError = e;
            }
            try {
                return new YoloDetector(load(context, assetName, Accelerator.GPU, Accelerator.CPU),
                        inputSize, "GPU+CPU");
            } catch (Exception e) {
                Log.w(TAG, "GPU+CPU failed for " + assetName + ": " + e.getMessage());
                lastError = e;
            }
        }
        try {
            return new YoloDetector(load(context, assetName, Accelerator.CPU), inputSize,
                    backend == Backend.GPU ? "CPU (GPU failed)" : "CPU");
        } catch (Exception e) {
            if (lastError != null) e.addSuppressed(lastError);
            throw e;
        }
    }

    private static CompiledModel load(Context context, String assetName, Accelerator... accelerators)
            throws Exception {
        CompiledModel.Options options = new CompiledModel.Options(accelerators);
        // 4 CPU threads: the Snapdragon 685 has 4 fast + 4 slow cores.
        options.setCpuOptions(new CompiledModel.CpuOptions(4, null, null));
        return CompiledModel.create(context.getAssets(), assetName, options);
    }

    /**
     * @param frame    camera frame, possibly still sideways
     * @param rotation degrees to rotate {@code frame} to make it upright (0/90/180/270).
     *                 Boxes come back in UPRIGHT frame pixels.
     */
    public List<Detection> detect(Bitmap frame, int rotation, String[] labels, float scoreThreshold,
                                  float iouThreshold) throws Exception {
        long t0 = System.nanoTime();
        preprocess(frame, rotation);
        inputs.get(0).writeFloat(inputFloats);

        long t1 = System.nanoTime();
        model.run(inputs, outputs);
        float[] out = outputs.get(0).readFloat();

        long t2 = System.nanoTime();
        List<Detection> detections =
                YoloOutputParser.parse(out, inputSize, labels, scoreThreshold, iouThreshold, letterbox);
        long t3 = System.nanoTime();

        lastPreprocessMs = (t1 - t0) / 1e6;
        lastInferenceMs = (t2 - t1) / 1e6;
        lastPostprocessMs = (t3 - t2) / 1e6;
        return detections;
    }

    /**
     * Like {@link #detect}, but looks only at a CROP of the (upright) picture, letterboxed into the model input at its own
     * resolution. A small, far ball is then several times bigger for the detector than in the whole picture shrunk to 320
     * (see docs/roi_test_2026-12-06.md: centre camera, ball found in 62 % instead of 27 % of the flight frames).
     *
     * @param cropX, cropY, cropW, cropH the crop in UPRIGHT picture pixels
     * @return boxes in UPRIGHT picture pixels (already moved back out of the crop)
     */
    public List<Detection> detectCrop(Bitmap frame, int rotation, int cropX, int cropY, int cropW, int cropH,
                                      String[] labels, float scoreThreshold, float iouThreshold) throws Exception {
        long t0 = System.nanoTime();
        Letterbox lb = new Letterbox(cropW, cropH, inputSize);
        Matrix m = new Matrix();                                   // rotate upright, move the crop to the corner, scale, pad
        FrameConverter.setUprightMatrix(m, rotation, frame.getWidth(), frame.getHeight());
        m.postTranslate(-cropX, -cropY);
        m.postScale(lb.scale, lb.scale);
        m.postTranslate(lb.padX, lb.padY);
        inputCanvas.drawColor(Color.rgb(114, 114, 114));
        inputCanvas.drawBitmap(frame, m, filterPaint);
        inputBitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize);
        ImageTensor.pack(pixels, inputFloats, CHANNELS_FIRST);
        inputs.get(0).writeFloat(inputFloats);
        long t1 = System.nanoTime();
        model.run(inputs, outputs);
        float[] out = outputs.get(0).readFloat();
        long t2 = System.nanoTime();
        List<Detection> local = YoloOutputParser.parse(out, inputSize, labels, scoreThreshold, iouThreshold, lb);
        List<Detection> result = new java.util.ArrayList<>(local.size());
        for (Detection d : local) {
            result.add(new Detection(d.classId, d.label, d.score, d.left + cropX, d.top + cropY, d.right + cropX, d.bottom + cropY));
        }
        lastPreprocessMs = (t1 - t0) / 1e6;
        lastInferenceMs = (t2 - t1) / 1e6;
        lastPostprocessMs = (System.nanoTime() - t2) / 1e6;
        return result;
    }

    private void preprocess(Bitmap frame, int rotation) {
        int w = FrameConverter.uprightWidth(frame.getWidth(), frame.getHeight(), rotation);
        int h = FrameConverter.uprightHeight(frame.getWidth(), frame.getHeight(), rotation);
        if (letterbox == null || letterbox.sourceWidth != w || letterbox.sourceHeight != h
                || letterboxRotation != rotation) {
            letterbox = new Letterbox(w, h, inputSize);
            letterboxRotation = rotation;
            // One matrix does both steps: rotate upright, then scale + pad into the square.
            FrameConverter.setUprightMatrix(letterboxMatrix, rotation, frame.getWidth(), frame.getHeight());
            letterboxMatrix.postScale(letterbox.scale, letterbox.scale);
            letterboxMatrix.postTranslate(letterbox.padX, letterbox.padY);
        }
        // Grey padding (114,114,114) is what Ultralytics uses during training.
        inputCanvas.drawColor(Color.rgb(114, 114, 114));
        inputCanvas.drawBitmap(frame, letterboxMatrix, filterPaint);

        inputBitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize);
        ImageTensor.pack(pixels, inputFloats, CHANNELS_FIRST);
    }

    public String getActiveAccelerator() {
        return activeAccelerator;
    }

    public double getLastPreprocessMs() {
        return lastPreprocessMs;
    }

    public double getLastInferenceMs() {
        return lastInferenceMs;
    }

    public double getLastPostprocessMs() {
        return lastPostprocessMs;
    }

    @Override
    public void close() {
        for (TensorBuffer b : inputs) b.close();
        for (TensorBuffer b : outputs) b.close();
        model.close();
        inputBitmap.recycle();
    }
}
