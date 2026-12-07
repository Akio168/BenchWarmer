package com.benchwarmer.camera;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.util.Log;

import com.benchwarmer.shots.ClipPlanner;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Saves CLEAN camera frames (no boxes, no trail) as JPEG files, for two uses later:
 * labelling the real result of each shot, and training the v3 detector on pictures taken exactly
 * the way the app sees them (same lens, resolution and angle).
 *
 * Which frames to save is decided by the plain-Java {@link ClipPlanner}; this class only does the
 * Android work:
 *  - It keeps a small pool of reusable Bitmaps. A frame is COPIED into a pooled Bitmap (the pipeline
 *    reuses its own Bitmap every frame, so it can't be handed to another thread).
 *  - A background thread compresses the copies to JPEG and gives the Bitmap back to the pool.
 *  - If the pool is empty (the encoder can't keep up) the frame is dropped instead of slowing the
 *    camera thread down. The count of dropped frames is shown so we can see if it happens.
 *
 * Files go into the given folder as f000123_clip.jpg / f000123_bg.jpg, where 123 is the frame number
 * in the session's CSV (see DetectionLog), so a picture can be matched with its detections.
 *
 * Threading: {@link #onFrame} and {@link #close} are called from the camera analysis thread only.
 */
public final class ClipSaver implements Closeable {

    private static final String TAG = "Bench";
    private static final int JPEG_QUALITY = 85;
    /** Pictures kept in memory before a shot starts: 8 kept frames ≈ 1 s at 15 FPS (every 2nd frame). */
    private static final int PRE_ROLL_FRAMES = 8;
    /** Upper limit for the memory the pool may use. */
    private static final long MAX_POOL_BYTES = 80L * 1024 * 1024;
    /** Safety valve: never write more than this many files in one session. */
    private static final int MAX_FILES = 6000;

    private static final class Entry {
        final Bitmap bitmap;
        final int frameIndex;

        Entry(Bitmap bitmap, int frameIndex) {
            this.bitmap = bitmap;
            this.frameIndex = frameIndex;
        }
    }

    private final File dir;
    private final int width, height;                    // upright size of the saved pictures
    private final int maxBitmaps;
    private final ClipPlanner planner = new ClipPlanner(2, 1.0);
    private final ArrayBlockingQueue<Bitmap> free;      // thread-safe: the encoder thread returns Bitmaps here
    private final ArrayDeque<Entry> ring = new ArrayDeque<>();   // analysis thread only
    private final ExecutorService encoder = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(() -> {
            // Lowest priority: the models should win when the phone is busy.
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "clip-encoder");
        t.setDaemon(true);
        return t;
    });
    private final Matrix matrix = new Matrix();
    private int created = 0;

    private final AtomicInteger saved = new AtomicInteger();
    private final AtomicInteger dropped = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private final AtomicLong encodeNanos = new AtomicLong();

    /**
     * @param dir    folder for the JPEGs (created if needed)
     * @param width  upright frame width in pixels
     * @param height upright frame height in pixels
     */
    public ClipSaver(File dir, int width, int height) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("can't create " + dir);
        this.dir = dir;
        this.width = width;
        this.height = height;
        long bytesPerBitmap = 4L * width * height;
        this.maxBitmaps = (int) Math.max(PRE_ROLL_FRAMES + 4, Math.min(24, MAX_POOL_BYTES / bytesPerBitmap));
        this.free = new ArrayBlockingQueue<>(maxBitmaps);
    }

    /**
     * Looks at one camera frame and saves it if the planner says so.
     *
     * @param frame      the camera frame as delivered (maybe sideways; it is rotated while copying)
     * @param rotation   degrees to turn it upright (0 in landscape mode)
     * @param frameIndex frame number in the session's CSV
     * @param shotActive true while the shot detector is following an attempt
     */
    public void onFrame(Bitmap frame, int rotation, int frameIndex, double tSec, boolean shotActive) {
        ClipPlanner.Decision d = planner.onFrame(tSec, shotActive);
        if (d.flushRing) {
            for (Entry e = ring.pollFirst(); e != null; e = ring.pollFirst()) write(e, "clip");
        }
        if (d.action == ClipPlanner.Action.SKIP) return;

        Bitmap copy = copyOf(frame, rotation);
        if (copy == null) {
            dropped.incrementAndGet();
            return;
        }
        Entry entry = new Entry(copy, frameIndex);
        switch (d.action) {
            case BUFFER:
                ring.addLast(entry);
                if (ring.size() > PRE_ROLL_FRAMES) free.offer(ring.pollFirst().bitmap);   // oldest falls out
                break;
            case CLIP:
                write(entry, "clip");
                break;
            default:
                write(entry, "bg");
        }
    }

    /**
     * Saves this frame as f000123_bg.jpg right away, without asking the shot planner (the dribble recorder paces the frames itself,
     * see dribble/FramePacer). Dropped, like any frame, when no pooled Bitmap is free.
     */
    public void saveBackground(Bitmap frame, int rotation, int frameIndex) {
        Bitmap copy = copyOf(frame, rotation);
        if (copy == null) {
            dropped.incrementAndGet();
            return;
        }
        write(new Entry(copy, frameIndex), "bg");
    }

    /** A pooled Bitmap holding an upright copy of {@code frame}, or null if none is free. */
    private Bitmap copyOf(Bitmap frame, int rotation) {
        Bitmap b = free.poll();
        if (b == null && created < maxBitmaps) {
            b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            created++;
        }
        if (b == null) return null;
        FrameConverter.setUprightMatrix(matrix, rotation, frame.getWidth(), frame.getHeight());
        new Canvas(b).drawBitmap(frame, matrix, null);
        return b;
    }

    private void write(Entry e, String kind) {
        if (saved.get() + failed.get() >= MAX_FILES) {         // safety valve: just give the Bitmap back
            dropped.incrementAndGet();
            free.offer(e.bitmap);
            return;
        }
        File file = new File(dir, String.format(Locale.US, "f%06d_%s.jpg", e.frameIndex, kind));
        encoder.execute(() -> {
            long t0 = System.nanoTime();
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file), 1 << 16)) {
                e.bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out);
                saved.incrementAndGet();
            } catch (IOException ex) {
                failed.incrementAndGet();
                Log.e(TAG, "Could not save " + file, ex);
            } finally {
                encodeNanos.addAndGet(System.nanoTime() - t0);
                free.offer(e.bitmap);
            }
        });
    }

    /** One line for the screen / log: how many pictures were saved, dropped, and the average encode time. */
    public String stats() {
        int n = saved.get();
        return String.format(Locale.US, "%d pics saved, %d dropped%s, %.0f ms/JPEG", n, dropped.get(),
                failed.get() > 0 ? ", " + failed.get() + " FAILED" : "", n == 0 ? 0 : encodeNanos.get() / 1e6 / n);
    }

    public int savedCount() {
        return saved.get();
    }

    public int droppedCount() {
        return dropped.get();
    }

    /** Finishes the pictures that are still being written (waits at most 2 s), then frees the memory. */
    @Override
    public void close() {
        ring.clear();                  // buffered pre-roll pictures that never became a clip are not saved
        encoder.shutdown();
        boolean finished = false;
        try {
            finished = encoder.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        if (finished) {
            for (Bitmap b = free.poll(); b != null; b = free.poll()) b.recycle();
        }
        Log.i(TAG, "ClipSaver closed: " + stats());
    }
}
