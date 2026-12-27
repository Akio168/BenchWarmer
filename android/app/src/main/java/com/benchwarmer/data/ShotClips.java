package com.benchwarmer.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pictures of the player's own shots, from the folders the session recorder keeps on this phone (nothing is downloaded or sent).
 * Everything here reads files, so call it off the UI thread.
 */
public final class ShotClips {

    private ShotClips() { }

    /**
     * A clip chosen by hand and packed into this build ({@code assets/loading/00.jpg}, ...; git-ignored, so a fresh clone has
     * none). When there is one, it is shown instead of the automatically picked shot.
     *
     * @return the pictures in order, or null when the app was built without them
     */
    public static Bitmap[] bundledClip(Context context) {
        try {
            String[] names = context.getAssets().list("loading");
            if (names == null || names.length == 0) return null;
            Arrays.sort(names);
            Bitmap[] out = new Bitmap[names.length];
            for (int i = 0; i < names.length; i++) {
                try (InputStream in = context.getAssets().open("loading/" + names[i])) {
                    out[i] = BitmapFactory.decodeStream(in);
                }
                if (out[i] == null) return null;
            }
            return out;
        } catch (IOException e) {
            Log.w("Bench", "Could not read the packed loading clip", e);
            return null;
        }
    }

    /**
     * An upright, softly blurred strip of the newest recorded shot, for the loading screen.
     *
     * The finished small pictures are kept in the app's cache, because preparing them takes over a second on this phone.
     *
     * @return the prepared pictures in order, or null when none have been prepared yet
     */
    public static Bitmap[] loadingClip(Context context) {
        File[] saved = new File(context.getCacheDir(), "loading").listFiles((dir, n) -> n.endsWith(".jpg"));
        if (saved == null || saved.length == 0) return null;
        Arrays.sort(saved);
        Bitmap[] out = new Bitmap[saved.length];
        for (int i = 0; i < saved.length; i++) {
            out[i] = BitmapFactory.decodeFile(saved[i].getPath());
            if (out[i] == null) return null;
        }
        return out;
    }

    /**
     * Prepares the clip (a shot that went in) for the next start, if a newer session has been recorded since the last time (or none is prepared).
     *
     * @param aspect width / height of the screen
     * @return the new pictures, or null when there was nothing to do
     */
    public static Bitmap[] prepareLoadingClip(Context context, float aspect) {
        File root = context.getExternalFilesDir("sessions");
        File[] folders = root == null ? null : root.listFiles((dir, n) -> n.startsWith("session_") && n.endsWith("_frames"));
        if (folders == null || folders.length == 0) return null;
        Arrays.sort(folders, Collections.reverseOrder());           // the names carry date and time: newest first
        File cache = new File(context.getCacheDir(), "loading");
        File made = new File(cache, "hoop_" + folders[0].getName());
        if (made.exists()) return null;
        Bitmap[] clip = build(folders, aspect);
        if (!cache.isDirectory() && !cache.mkdirs()) return clip;
        File[] old = cache.listFiles();
        if (old != null) for (File f : old) f.delete();
        try {
            for (int i = 0; clip != null && i < clip.length; i++) {
                try (FileOutputStream out = new FileOutputStream(new File(cache, String.format(Locale.US, "%02d.jpg", i)))) {
                    clip[i].compress(Bitmap.CompressFormat.JPEG, 92, out);
                }
            }
            made.createNewFile();                                   // written last: a half-written clip is made again
        } catch (IOException e) {
            Log.w("Bench", "Loading clip not saved", e);
        }
        return clip;
    }

    private static Bitmap[] build(File[] folders, float aspect) {
        float cropFraction = aspect * 3 / 4;                        // how much of a 4:3 picture's width an upright crop keeps
        Shot best = null;
        float bestGap = Float.MAX_VALUE, bestCentre = 0.5f;
        int looked = 0;
        for (File folder : folders) {
            for (Run run : madeRuns(folder, 18, 4)) {
                Shot shot = read(folder, run.names);
                if (shot == null) continue;
                float rim = run.rim < 0 ? shot.column : run.rim, gap = Math.abs(rim - shot.column);
                // Aim between the player and the hoop, but never so far that the player leaves the strip.
                float reach = 0.3f * cropFraction;
                float centre = shot.column + Math.max(-reach, Math.min(reach, (rim - shot.column) / 2));
                if (gap < bestGap) {
                    best = shot;
                    bestGap = gap;
                    bestCentre = centre;
                }
                looked++;
                if (bestGap <= 0.7f * cropFraction || looked >= 8) return strip(best, bestCentre, aspect);   // both fit, or enough tried
            }
        }
        return best == null ? null : strip(best, bestCentre, aspect);
    }

    /** The pictures of one shot at half size (enough for a blurred background) and where the player is, 0 = left edge, 1 = right. */
    private static final class Shot {
        final Bitmap[] pictures;
        final float column;

        Shot(Bitmap[] pictures, float column) {
            this.pictures = pictures;
            this.column = column;
        }
    }

    private static Shot read(File folder, List<String> run) {
        BitmapFactory.Options half = new BitmapFactory.Options();
        half.inSampleSize = 2;
        Bitmap[] pictures = new Bitmap[run.size()];
        int[][] grey = new int[run.size()][];
        int w = 80, h = 60, skip = w * (h / 3);                     // the top third (ball in the air) does not say where the player is
        for (int i = 0; i < run.size(); i++) {
            pictures[i] = BitmapFactory.decodeFile(new File(folder, run.get(i)).getPath(), half);
            if (pictures[i] == null) return null;
            grey[i] = new int[w * h - skip];
            Bitmap.createScaledBitmap(pictures[i], w, h, true).getPixels(grey[i], 0, w, 0, h / 3, w, h - h / 3);
            for (int p = 0; p < grey[i].length; p++) grey[i][p] = Color.green(grey[i][p]);
        }
        return new Shot(pictures, (ClipPicker.motionColumn(grey, w) + 0.5f) / w);
    }

    /** One picture from the middle of a made shot of the session recorded in {@code recording} (its CSV name), or null. */
    public static Bitmap still(Context context, String recording) {
        File root = context.getExternalFilesDir("sessions");
        if (root == null || recording.isEmpty()) return null;
        File folder = new File(root, recording.replace(".csv", "_frames"));
        List<Run> made = madeRuns(folder, 12, 1);
        if (made.isEmpty()) return null;
        List<String> run = made.get(0).names;
        return BitmapFactory.decodeFile(new File(folder, run.get(run.size() / 2)).getPath());
    }

    /** The picture names of one made shot, and the hoop's place across the picture (0 to 1, negative = unknown). */
    private static final class Run {
        final List<String> names;
        final float rim;

        Run(List<String> names, float rim) {
            this.names = names;
            this.rim = rim;
        }
    }

    /** The pictures of up to {@code wanted} made shots of one session, the latest shot first. */
    private static List<Run> madeRuns(File folder, int max, int wanted) {
        List<Run> out = new ArrayList<>();
        String[] names = folder.list();
        File recording = new File(folder.getParentFile(), folder.getName().replace("_frames", ".csv"));
        if (names == null || !recording.isFile()) return out;
        try (FileReader in = new FileReader(recording)) {
            List<int[]> made = ClipPicker.madeShots(in);
            for (int i = made.size() - 1; i >= 0 && out.size() < wanted; i--) {
                List<String> run = ClipPicker.shotRun(names, made.get(i)[0], made.get(i)[1], max);
                if (!run.isEmpty()) out.add(new Run(run, made.get(i)[2] / 1000f));
            }
        } catch (IOException | NumberFormatException e) {
            Log.w("Bench", "Could not read " + recording.getName(), e);      // a half-written line: skip this session
        }
        return out;
    }

    private static Bitmap[] strip(Shot shot, float centre, float aspect) {
        Bitmap[] out = new Bitmap[shot.pictures.length];
        for (int i = 0; i < out.length; i++) {
            Bitmap full = shot.pictures[i];
            int cropWidth = Math.min(full.getWidth(), Math.round(full.getHeight() * aspect));
            int left = Math.max(0, Math.min(full.getWidth() - cropWidth, Math.round(centre * full.getWidth() - cropWidth / 2f)));
            Bitmap crop = Bitmap.createBitmap(full, left, 0, cropWidth, full.getHeight());
            // Shrinking to 120 px wide and one 3x3 average gives the soft look; the screen scales it back up smoothly.
            out[i] = blur(Bitmap.createScaledBitmap(crop, 120, Math.round(120 / aspect), true));
        }
        return out;
    }

    private static Bitmap blur(Bitmap in) {
        int w = in.getWidth(), h = in.getHeight();
        int[] from = new int[w * h], to = new int[w * h];
        in.getPixels(from, 0, w, 0, 0, w, h);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = 0, g = 0, b = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int c = from[Math.max(0, Math.min(h - 1, y + dy)) * w + Math.max(0, Math.min(w - 1, x + dx))];
                        r += Color.red(c);
                        g += Color.green(c);
                        b += Color.blue(c);
                    }
                }
                to[y * w + x] = Color.rgb(r / 9, g / 9, b / 9);
            }
        }
        return Bitmap.createBitmap(to, w, h, Bitmap.Config.ARGB_8888);
    }
}
