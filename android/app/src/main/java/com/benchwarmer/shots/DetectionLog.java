package com.benchwarmer.shots;

import com.benchwarmer.ml.Detection;

import java.io.Closeable;
import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Locale;

/**
 * Session recorder: writes every frame's detections to a CSV so a real court session can be
 * replayed on the PC (ReplayTest) through exactly the same ShotSession code.
 *
 * Format (same columns as the Colab replay CSVs from 05_video_detections, so ReplayTest reads both):
 * <pre>
 * #source=phone,width=640,height=480,model=yolo26n_320_ballrim_v1_int8.tflite,camera=behind
 * frame,t,cls,score,x1,y1,x2,y2,moving
 * 0,12.345,-1,0,0,0,0,0,0          ← one marker row per frame (so frames with no boxes exist too);
 * 0,12.345,0,0.8123,301.2,...        last column = 1 while the camera was moving (gyroscope)
 * 0,12.345,1,0.9012,...              ← cls 0 = ball, 1 = rim, 2 = person
 * #shot,13.500,14.200,MAKE,dropped through the rim   ← what the app decided: attempt time, result time,
 * #label,13.500,MISS                                    verdict, reason. The user's correction of the
 * </pre>                                                shot with that attempt time (the LAST #label for an
 *                                                       attempt time wins). Values: MAKE, MISS, NOSHOT.
 * #note,text                                           ← free text the user typed for this recording ("20 min centre, bank shots");
 *                                                       written when the file starts and whenever the text changes.
 * #setup,pose=...,person_detector=...,calibrated=...  ← which optional models were running (written when the file starts and
 *                                                       whenever one changes), so slow or odd sessions can be explained later.
 * Lines starting with # are ignored by the replay's detection reader.
 *
 * Plain Java: the app gives it a file writer, tests give it a StringWriter. Not thread-safe
 * (called from the camera analysis thread only).
 */
public final class DetectionLog implements Closeable {

    /** Flush to disk every this many frames, so a crash loses at most a couple of seconds. */
    static final int FLUSH_EVERY_FRAMES = 30;

    private final Writer out;
    private int frame;

    /**
     * @param out    where to write (the caller should wrap a file in a BufferedWriter)
     * @param width  frame width in pixels (coordinates below are in this upright frame)
     * @param height frame height in pixels
     * @param model  detector file name, for the record
     */
    public DetectionLog(Writer out, int width, int height, String model) throws IOException {
        this(out, width, height, model, "unknown");
    }

    /** @param camera where the phone stands: a {@link CameraPosition#tag()} (or "unknown") */
    public DetectionLog(Writer out, int width, int height, String model, String camera) throws IOException {
        this.out = out;
        out.write(String.format(Locale.US, "#source=phone,width=%d,height=%d,model=%s,camera=%s\n",
                width, height, model, camera));
        out.write("frame,t,cls,score,x1,y1,x2,y2,moving\n");
    }

    /** Records one processed frame (call it for every frame, even when nothing was detected). */
    public void frame(double t, List<Detection> detections, boolean cameraMoving) throws IOException {
        String prefix = String.format(Locale.US, "%d,%.3f,", frame, t);
        out.write(prefix + "-1,0,0,0,0,0," + (cameraMoving ? 1 : 0) + "\n");
        for (Detection d : detections) {
            int cls = classId(d.label);
            if (cls < 0) continue;
            out.write(prefix + String.format(Locale.US, "%d,%.4f,%.1f,%.1f,%.1f,%.1f\n",
                    cls, d.score, d.left, d.top, d.right, d.bottom));
        }
        frame++;
        if (frame % FLUSH_EVERY_FRAMES == 0) out.flush();
    }

    /** Records the app's verdict, as a comment line (the replay recomputes it, this is for comparing). */
    public void shot(ShotEvent e) throws IOException {
        out.write(String.format(Locale.US, "#shot,%.3f,%.3f,%s,%s%s\n",
                e.attemptTime, e.resultTime, e.made ? "MAKE" : "MISS", e.reason,
                Double.isNaN(e.modelMakeProbability) ? "" : String.format(Locale.US, ",model=%.3f", e.modelMakeProbability)
                        + (Double.isNaN(e.modelRealProbability) ? "" : String.format(Locale.US, ",model2=%.3f", e.modelRealProbability))));
    }

    /** Records an attempt the app dropped as "not a throw" (not counted, not shown): so the decision can be audited against the recording. */
    public void dropped(double attemptTime, String why) throws IOException {
        out.write(String.format(Locale.US, "#dropped,%.3f,%s\n", attemptTime, why.replaceAll("[\r\n,]+", " ")));
    }

    /** Records the user's note for this recording (one line; line breaks become spaces). */
    public void note(String text) throws IOException {
        String oneLine = text.replaceAll("[\r\n]+", " ");
        out.write("#note," + oneLine + "\n");
        out.flush();
    }

    /** Records which optional models / features are running now (one line of key=value pairs). */
    public void setup(String text) throws IOException {
        out.write("#setup," + text + "\n");
        out.flush();
    }

    /** Records that the dribble counter confirmed a bounce at time {@code t} (seconds): lets a dribble session be replayed and compared. */
    public void bounce(double t) throws IOException {
        out.write(String.format(Locale.US, "#bounce,%.3f\n", t));
    }

    /** Dribble game: where the two hand circles were at time {@code t} (picture-height units, mirrored x); NaN = not tracked (empty field). */
    public void hands(double t, double lx, double ly, double rx, double ry) throws IOException {
        out.write(String.format(Locale.US, "#hands,%.3f,%s,%s,%s,%s\n", t, num(lx), num(ly), num(rx), num(ry)));
    }

    /** Dribble game: a star event ("spawn", "caught", "caught-dead", "missed") with the star's id, position and the points it gave. */
    public void star(double t, String kind, int starId, double x, double y, int points) throws IOException {
        out.write(String.format(Locale.US, "#star,%.3f,%s,%d,%.4f,%.4f,%d\n", t, kind, starId, x, y, points));
    }

    /** A number for a CSV field: empty when NaN (= not tracked). */
    private static String num(double v) {
        return Double.isNaN(v) ? "" : String.format(Locale.US, "%.4f", v);
    }

    /** Records where on the court the shot with this attempt time was taken from (metres, basket at the origin). */
    public void shotPosition(double attemptTime, double x, double y) throws IOException {
        out.write(String.format(Locale.US, "#shotpos,%.3f,%.2f,%.2f\n", attemptTime, x, y));
    }

    /**
     * Records the user's correction of the shot whose attempt started at {@code attemptTime}:
     * the true result (made / not made), or "not a shot" (the app counted something that wasn't an attempt).
     */
    public void label(double attemptTime, Label label) throws IOException {
        out.write(String.format(Locale.US, "#label,%.3f,%s\n", attemptTime, label.name()));
        out.flush();                       // corrections are rare and precious: write them out right away
    }

    /** The user's answer for one shot. */
    public enum Label { MAKE, MISS, NOSHOT }

    public int frames() {
        return frame;
    }

    @Override
    public void close() throws IOException {
        out.close();
    }

    /** Our class numbers: the same for every model, whatever order its labels are in. */
    static int classId(String label) {
        if ("ball".equals(label) || "sports ball".equals(label)) return 0;
        if ("rim".equals(label)) return 1;
        if ("person".equals(label)) return 2;
        if ("ballcolor".equals(label)) return 3;        // dribble mode: a ball found by its COLOUR (not by the detector)
        return -1;
    }
}
