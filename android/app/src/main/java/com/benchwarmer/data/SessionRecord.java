package com.benchwarmer.data;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One finished (or still running) shooting session as it is kept in the history: when it was, how it went and where the shots were taken.
 *
 * It is saved as a small text file (one "key=value" per line, one "spot=x,y,made" line per located shot). Plain Java with no Android
 * or JSON classes, so it can be unit-tested on the PC.
 */
public final class SessionRecord {

    /** One located shot: court position in metres (basket at the origin) and whether it went in. */
    public static final class Spot {
        public final double x, y;
        public final boolean made;

        public Spot(double x, double y, boolean made) {
            this.x = x;
            this.y = y;
            this.made = made;
        }
    }

    public final long startedAtMillis;      // wall clock when Start was tapped; also the record's identity (file name)
    public final double durationSec;
    public final int makes, attempts, bestStreak;
    public final String camera;             // CameraPosition tag: behind / sideline / center
    public final String court;              // CourtModel.Type name
    public final String recording;          // the session CSV this came from ("" if recording was off)
    public final List<Spot> spots;
    public final long updatedAtMillis;      // when this record last changed; the newer copy wins in a backup

    public SessionRecord(long startedAtMillis, double durationSec, int makes, int attempts, int bestStreak, String camera,
                         String court, String recording, List<Spot> spots) {
        this(startedAtMillis, durationSec, makes, attempts, bestStreak, camera, court, recording, spots, startedAtMillis);
    }

    public SessionRecord(long startedAtMillis, double durationSec, int makes, int attempts, int bestStreak, String camera,
                         String court, String recording, List<Spot> spots, long updatedAtMillis) {
        this.updatedAtMillis = updatedAtMillis;
        this.startedAtMillis = startedAtMillis;
        this.durationSec = durationSec;
        this.makes = makes;
        this.attempts = attempts;
        this.bestStreak = bestStreak;
        this.camera = camera == null ? "" : camera;
        this.court = court == null ? "" : court;
        this.recording = recording == null ? "" : recording;
        this.spots = new ArrayList<>(spots);
    }

    /** Field-goal percentage, 0 when nothing was shot. */
    public double percent() {
        return attempts == 0 ? 0 : 100.0 * makes / attempts;
    }

    public String toText() {
        StringBuilder sb = new StringBuilder("v1\n");
        sb.append("started=").append(startedAtMillis).append('\n');
        sb.append(String.format(Locale.US, "duration=%.1f\n", durationSec));
        sb.append("makes=").append(makes).append('\n');
        sb.append("attempts=").append(attempts).append('\n');
        sb.append("streak=").append(bestStreak).append('\n');
        sb.append("camera=").append(camera).append('\n');
        sb.append("court=").append(court).append('\n');
        sb.append("recording=").append(recording).append('\n');
        sb.append("updated=").append(updatedAtMillis).append('\n');
        for (Spot s : spots) sb.append(String.format(Locale.US, "spot=%.3f,%.3f,%d\n", s.x, s.y, s.made ? 1 : 0));
        return sb.toString();
    }

    /** The record written by {@link #toText()}, or null when the text is not a readable record (half-written or foreign file). */
    public static SessionRecord fromText(String text) {
        if (text == null) return null;
        String[] lines = text.split("\n");
        if (lines.length == 0 || !"v1".equals(lines[0].trim())) return null;
        long started = -1, updated = -1;
        double duration = 0;
        int makes = -1, attempts = -1, streak = 0;
        String camera = "", court = "", recording = "";
        List<Spot> spots = new ArrayList<>();
        try {
            for (int i = 1; i < lines.length; i++) {
                String line = lines[i].trim();
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String key = line.substring(0, eq), value = line.substring(eq + 1);
                switch (key) {
                    case "started": started = Long.parseLong(value); break;
                    case "duration": duration = Double.parseDouble(value); break;
                    case "makes": makes = Integer.parseInt(value); break;
                    case "attempts": attempts = Integer.parseInt(value); break;
                    case "streak": streak = Integer.parseInt(value); break;
                    case "camera": camera = value; break;
                    case "court": court = value; break;
                    case "recording": recording = value; break;
                    case "updated": updated = Long.parseLong(value); break;
                    case "spot": {
                        String[] p = value.split(",");
                        spots.add(new Spot(Double.parseDouble(p[0]), Double.parseDouble(p[1]), "1".equals(p[2])));
                        break;
                    }
                    default: break;             // a key from a newer version: ignore it
                }
            }
        } catch (RuntimeException e) {          // NumberFormatException or a short "spot" line
            return null;
        }
        if (started < 0 || makes < 0 || attempts < 0) return null;
        return new SessionRecord(started, duration, makes, attempts, streak, camera, court, recording, spots,
                updated < 0 ? started : updated);
    }
}
