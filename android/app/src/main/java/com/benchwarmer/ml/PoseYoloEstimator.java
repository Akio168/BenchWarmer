package com.benchwarmer.ml;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.util.Log;

import com.benchwarmer.camera.FrameConverter;
import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.TensorBuffer;

import java.util.List;

/**
 * Runs the 17-point YOLO pose model (yolo26n-pose, see ml/notebooks/06_export_pose) on a CROP of the camera picture.
 *
 * Why a crop: the model sees only a small square (256 px). Shown the whole picture, a distant player is a few pixels;
 * shown a crop around the player, he fills the square. The caller (VisionPipeline) chooses the crop, centred on the
 * shooter and moved along as he moves.
 *
 * Like {@link YoloDetector}: not thread-safe, create / use / close on ONE thread. Decoding is in {@link PoseYoloParser},
 * mapping back to the picture in {@link PoseConvert} (both tested without a phone).
 */
public final class PoseYoloEstimator implements AutoCloseable {

    private static final String TAG = "PoseYolo";
    private static final float SCORE_THRESHOLD = 0.30f, IOU_THRESHOLD = 0.5f;

    private final CompiledModel model;
    private final List<TensorBuffer> inputs, outputs;
    private final int inputSize;
    private final String activeAccelerator;
    private final Bitmap inputBitmap;
    private final Canvas inputCanvas;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();
    private final int[] pixels;
    private final float[] inputFloats;
    private double lastInferenceMs;

    private PoseYoloEstimator(CompiledModel model, int inputSize, String accelerator) throws Exception {
        this.model = model;
        this.inputSize = inputSize;
        this.activeAccelerator = accelerator;
        this.inputs = model.createInputBuffers();
        this.outputs = model.createOutputBuffers();
        this.inputBitmap = Bitmap.createBitmap(inputSize, inputSize, Bitmap.Config.ARGB_8888);
        this.inputCanvas = new Canvas(inputBitmap);
        this.pixels = new int[inputSize * inputSize];
        this.inputFloats = new float[inputSize * inputSize * 3];
    }

    /** Loads the model from assets/ on the CPU (4 threads); tries the GPU first when {@code gpu} is true. */
    public static PoseYoloEstimator create(Context context, String assetName, int inputSize, boolean gpu) throws Exception {
        Exception last = null;
        if (gpu) {
            try {
                return new PoseYoloEstimator(load(context, assetName, Accelerator.GPU, Accelerator.CPU), inputSize, "GPU+CPU");
            } catch (Exception e) {
                Log.w(TAG, "GPU failed for " + assetName + ": " + e.getMessage());
                last = e;
            }
        }
        try {
            return new PoseYoloEstimator(load(context, assetName, Accelerator.CPU), inputSize, gpu ? "CPU (GPU failed)" : "CPU");
        } catch (Exception e) {
            if (last != null) e.addSuppressed(last);
            throw e;
        }
    }

    private static CompiledModel load(Context context, String assetName, Accelerator... accelerators) throws Exception {
        CompiledModel.Options options = new CompiledModel.Options(accelerators);
        options.setCpuOptions(new CompiledModel.CpuOptions(4, null, null));
        return CompiledModel.create(context.getAssets(), assetName, options);
    }

    /**
     * Finds the person in the crop that is most likely the one we follow: high score and near the middle of the crop.
     *
     * @param frame    camera frame, possibly sideways
     * @param rotation degrees to make it upright
     * @param cropX, cropY, cropW, cropH  the crop in UPRIGHT picture pixels (the whole picture works too)
     * @return the person in MODEL-INPUT pixels (use {@link PoseConvert}), or null if nobody was found
     */
    public PoseYoloParser.Person estimate(Bitmap frame, int rotation, int cropX, int cropY, int cropW, int cropH) throws Exception {
        Letterbox lb = new Letterbox(cropW, cropH, inputSize);
        // One matrix: rotate upright, move the crop to the corner, scale into the square, add the grey bars.
        FrameConverter.setUprightMatrix(matrix, rotation, frame.getWidth(), frame.getHeight());
        matrix.postTranslate(-cropX, -cropY);
        matrix.postScale(lb.scale, lb.scale);
        matrix.postTranslate(lb.padX, lb.padY);
        inputCanvas.drawColor(Color.rgb(114, 114, 114));
        inputCanvas.drawBitmap(frame, matrix, paint);
        inputBitmap.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize);
        ImageTensor.pack(pixels, inputFloats, YoloDetector.CHANNELS_FIRST);
        inputs.get(0).writeFloat(inputFloats);

        long t0 = System.nanoTime();
        model.run(inputs, outputs);
        float[] out = outputs.get(0).readFloat();
        lastInferenceMs = (System.nanoTime() - t0) / 1e6;

        List<PoseYoloParser.Person> people = PoseYoloParser.parse(out, inputSize, SCORE_THRESHOLD, IOU_THRESHOLD);
        PoseYoloParser.Person best = null;
        double bestRank = -1e9;
        float mid = inputSize / 2f;
        for (PoseYoloParser.Person p : people) {
            double dx = ((p.x1 + p.x2) / 2 - mid) / inputSize, dy = ((p.y1 + p.y2) / 2 - mid) / inputSize;
            double rank = p.score - 0.8 * Math.hypot(dx, dy);                 // the player we crop around is near the middle
            if (rank > bestRank) {
                bestRank = rank;
                best = p;
            }
        }
        return best;
    }

    public int inputSize() {
        return inputSize;
    }

    public String getActiveAccelerator() {
        return activeAccelerator;
    }

    public double getLastInferenceMs() {
        return lastInferenceMs;
    }

    @Override
    public void close() {
        for (TensorBuffer b : inputs) b.close();
        for (TensorBuffer b : outputs) b.close();
        model.close();
        inputBitmap.recycle();
    }
}
