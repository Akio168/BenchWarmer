package com.benchwarmer.shots;

import com.benchwarmer.tracking.BallTracker;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Test helper: the labelled recording sessions listed in docs/sessions_registry.csv (see docs/session_workflow.md), with their label
 * files (docs/labels/&lt;session&gt;_labels.csv: shot_no, truth, note) and a replay through the real {@link ShotSession}. The recordings
 * themselves are git-ignored (test_videos/), so sessions whose files are missing are skipped.
 */
final class SessionRegistry {

    static final File ROOT = new File("../../");

    /** One true label: MAKE, MISS or NOT_A_SHOT, keyed by the attempt time the phone wrote on its "#shot" line. */
    static final class Label {
        final String answer;
        final double key;
        boolean used;

        Label(String answer, double key) {
            this.answer = answer;
            this.key = key;
        }

        boolean real() {
            return !answer.equals("NOT_A_SHOT");
        }
    }

    static final class Entry {
        String session, date, view, camera, width, csvPath, labelFile, scoreOffset, videoOffset, notes;
        int ownMakes = -1, ownAttempts = -1;                 // the developer's own totals, -1 = not given
        File csv;
        List<Label> labels = new ArrayList<>();

        CameraPosition cameraPosition() {
            for (CameraPosition cp : CameraPosition.values()) if (cp.tag().equals(camera)) return cp;
            throw new IllegalArgumentException("unknown camera '" + camera + "' for " + session);
        }

        /** MMDD, the "day" column of the training table. */
        String day() {
            return date.substring(5, 7) + date.substring(8, 10);
        }

        List<Label> freshLabels() {
            List<Label> out = new ArrayList<>();
            for (Label l : labels) out.add(new Label(l.answer, l.key));
            return out;
        }
    }

    private SessionRegistry() {
    }

    /** Splits one CSV line; double quotes may hold commas. */
    static List<String> parseCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else if (c == '"') quoted = false;
                else cur.append(c);
            } else if (c == '"') quoted = true;
            else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else cur.append(c);
        }
        out.add(cur.toString());
        return out;
    }

    private static List<List<String>> readCsv(File f) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("﻿")) line = line.substring(1);
                if (!line.trim().isEmpty()) rows.add(parseCsvLine(line));
            }
        }
        return rows;
    }

    /** The attempt times of the phone's own "#shot" lines, in order (shot_no 1 = first). */
    static List<Double> attemptTimes(File session) throws IOException {
        List<Double> t = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(session))) {
            String line;
            while ((line = r.readLine()) != null) if (line.startsWith("#shot,")) t.add(Double.parseDouble(line.split(",")[1]));
        }
        return t;
    }

    /** All registered sessions whose recording and label file exist (missing ones are listed in {@code skipped}). Empty if the registry is absent. */
    static List<Entry> load(List<String> skipped) throws IOException {
        File reg = new File(ROOT, "docs/sessions_registry.csv");
        List<Entry> out = new ArrayList<>();
        if (!reg.isFile()) return out;
        List<List<String>> rows = readCsv(reg);
        List<String> head = rows.get(0);
        for (int i = 1; i < rows.size(); i++) {
            List<String> r = rows.get(i);
            Entry e = new Entry();
            e.session = r.get(head.indexOf("session"));
            e.date = r.get(head.indexOf("date"));
            e.view = r.get(head.indexOf("view"));
            e.camera = r.get(head.indexOf("camera"));
            e.width = r.get(head.indexOf("width"));
            e.csvPath = r.get(head.indexOf("csv_path"));
            e.labelFile = r.get(head.indexOf("label_file"));
            e.scoreOffset = r.get(head.indexOf("score_offset"));
            e.videoOffset = r.get(head.indexOf("video_offset"));
            e.notes = r.get(head.indexOf("notes"));
            String om = r.get(head.indexOf("own_makes")), oa = r.get(head.indexOf("own_attempts"));
            if (!om.trim().isEmpty()) e.ownMakes = Integer.parseInt(om.trim());
            if (!oa.trim().isEmpty()) e.ownAttempts = Integer.parseInt(oa.trim());
            e.csv = new File(new File(ROOT, "test_videos"), e.csvPath);
            File lab = new File(ROOT, e.labelFile);
            if (!e.csv.isFile() || !lab.isFile()) {
                if (skipped != null) skipped.add(e.session);
                continue;
            }
            List<Double> times = attemptTimes(e.csv);
            List<List<String>> lr = readCsv(lab);
            if (lr.size() - 1 != times.size()) {
                throw new IOException(e.session + ": " + (lr.size() - 1) + " labels but " + times.size() + " '#shot' lines (the label file does not belong to this recording)");
            }
            int ti = lr.get(0).indexOf("truth");
            for (int k = 1; k < lr.size(); k++) e.labels.add(new Label(lr.get(k).get(ti).trim(), times.get(k - 1)));
            out.add(e);
        }
        return out;
    }

    /**
     * ShotConfig with overrides like "throwCheck=false,rimRattleBounces=0" (public fields of ShotConfig: boolean, int or double).
     * Used by the scoreboard through -Dscore.cfg=... to compare settings without editing code.
     */
    static ShotConfig config(String overrides) {
        ShotConfig cfg = new ShotConfig();
        if (overrides == null || overrides.trim().isEmpty()) return cfg;
        for (String kv : overrides.split(",")) {
            String[] p = kv.split("=", 2);
            if (p.length != 2) throw new IllegalArgumentException("bad override '" + kv + "' (use name=value)");
            try {
                Field f = ShotConfig.class.getField(p[0].trim());
                String v = p[1].trim();
                if (f.getType() == boolean.class) f.setBoolean(cfg, Boolean.parseBoolean(v));
                else if (f.getType() == int.class) f.setInt(cfg, Integer.parseInt(v));
                else if (f.getType() == double.class) f.setDouble(cfg, Double.parseDouble(v));
                else throw new IllegalArgumentException("unsupported type for " + p[0]);
            } catch (NoSuchFieldException ex) {
                throw new IllegalArgumentException("ShotConfig has no public field '" + p[0] + "'");
            } catch (IllegalAccessException ex) {
                throw new IllegalArgumentException(ex);
            }
        }
        return cfg;
    }

    /** Replays the session with the registry's camera placement (not the recording's tag). */
    static ReplayTest.Result replay(Entry e, ShotConfig cfg) throws IOException {
        return ReplayTest.replay(e.csv, cfg, new BallTracker.Config(), e.cameraPosition());
    }

    /**
     * Greedy one-to-one match of replayed events to labels (attempt times within 0.6 s). Returns, per event, the matched label or null.
     * Marks the labels it uses in {@code labels} (pass {@link Entry#freshLabels()}).
     */
    static List<Label> match(List<ShotEvent> events, List<Label> labels) {
        List<Label> out = new ArrayList<>();
        for (ShotEvent ev : events) {
            Label best = null;
            double bestD = 0.6;
            for (Label l : labels) {
                double d = Math.abs(l.key - ev.attemptTime);
                if (!l.used && d < bestD) {
                    bestD = d;
                    best = l;
                }
            }
            if (best != null) best.used = true;
            out.add(best);
        }
        return out;
    }
}
