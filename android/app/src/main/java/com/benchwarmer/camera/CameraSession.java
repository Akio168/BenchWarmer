package com.benchwarmer.camera;

import android.content.Context;
import android.util.Log;
import android.util.Size;

import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sets up CameraX with two "use cases" running at the same time:
 *
 *  1. Preview       – draws the live camera image into a PreviewView on screen.
 *  2. ImageAnalysis – hands every camera frame to our code (later: YOLO + pose models).
 *
 * The analysis code runs on its own background thread (analysisExecutor), never on the
 * UI thread, so heavy work there can't freeze the screen.
 */
public class CameraSession {

    private static final String TAG = "CameraSession";

    private final Context context;

    // A single background thread. Frames are processed one at a time, in order.
    private final ExecutorService analysisExecutor = Executors.newSingleThreadExecutor();

    // Width (in pixels) of the frames given to our code; the height follows from the 4:3 shape.
    // 640 is fast. 1280 shows far-away things (the rim from half court) with 4x the pixels but
    // costs more time and heat. Takes effect the next time start() is called.
    private volatile int analysisWidth = 640;

    public CameraSession(Context context) {
        // Keep the application context, not the Activity, to avoid holding on to a closed screen.
        this.context = context.getApplicationContext();
    }

    public void setAnalysisWidth(int widthPx) {
        analysisWidth = widthPx;
    }

    /**
     * Starts the camera. CameraX ties the camera to the lifecycle of {@code owner}
     * (the Activity): it pauses automatically when the app goes to the background and
     * resumes when it comes back, so we don't have to stop/start it by hand.
     */
    public void start(LifecycleOwner owner, PreviewView previewView, ImageAnalysis.Analyzer analyzer) {
        start(owner, previewView, analyzer, false);
    }

    /**
     * Same as above, but {@code useFrontCamera} chooses the selfie camera (the dribble trainer). CameraX mirrors the PREVIEW of the front
     * camera (like a mirror) but NOT the frames given to the analyzer: code that draws on top of the preview has to flip x itself.
     */
    public void start(LifecycleOwner owner, PreviewView previewView, ImageAnalysis.Analyzer analyzer, boolean useFrontCamera) {
        // Getting the camera provider is asynchronous: it returns a "future" (a result that
        // arrives later). addListener runs our code once it's ready, on the main thread.
        ListenableFuture<ProcessCameraProvider> providerFuture = ProcessCameraProvider.getInstance(context);

        providerFuture.addListener(() -> {
            try {
                ProcessCameraProvider provider = providerFuture.get();

                // Both streams use the same 4:3 shape (the sensor's native shape), so the
                // preview on screen and the frames we analyze show exactly the same view.
                // That lets the overlay draw boxes in the right place.
                ResolutionSelector fourByThree = new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .build();

                Preview preview = new Preview.Builder()
                        .setResolutionSelector(fourByThree)
                        .build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());

                // KEEP_ONLY_LATEST: if our analyzer is slower than the camera, old frames are
                // dropped and we always get the newest one. This keeps the app "live" instead
                // of falling further and further behind.
                // OUTPUT_IMAGE_FORMAT_RGBA_8888: CameraX converts the camera's native YUV frames
                // to RGBA for us, so image.toBitmap() is cheap and simple.
                // The analysis stream asks for a specific size; if the camera can't do exactly that,
                // it takes the closest smaller one, then the closest bigger one.
                int w = analysisWidth;
                ResolutionSelector analysisSelector = new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(new ResolutionStrategy(new Size(w, w * 3 / 4),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                        .build();
                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setResolutionSelector(analysisSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build();
                analysis.setAnalyzer(analysisExecutor, analyzer);

                provider.unbindAll(); // release anything bound before (e.g. after screen rotation)
                provider.bindToLifecycle(owner, useFrontCamera ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA,
                        preview, analysis);
                Log.i(TAG, "Camera started");
            } catch (Exception e) {
                Log.e(TAG, "Failed to start camera", e);
            }
        }, ContextCompat.getMainExecutor(context));
    }

    /**
     * Call when the screen is destroyed, to stop the background thread.
     *
     * @param cleanup optional work (e.g. closing ML models) to run on the analysis thread
     *                after the last frame, so it can't happen in the middle of a frame.
     */
    public void shutdown(Runnable cleanup) {
        if (cleanup != null) {
            analysisExecutor.execute(cleanup);
        }
        analysisExecutor.shutdown();
    }
}
