package com.benchwarmer.data;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The shooting history: one small text file per session in one folder ({@link SessionRecord}).
 * Saving the same session again (after each shot, or after a correction) replaces its file. Plain Java.
 *
 * A later move to a Room database would only need to replace this class.
 */
public final class HistoryStore {

    private static final String PREFIX = "shots_", SUFFIX = ".txt";

    private final File dir;

    public HistoryStore(File dir) {
        this.dir = dir;
    }

    /**
     * Writes the record; a session without any shot is not kept (and one that dropped back to zero shots is removed).
     * The text goes to a temporary file first, so a crash half-way can't destroy the earlier version.
     */
    public synchronized void save(SessionRecord r) throws IOException {
        if (r.attempts <= 0) {
            delete(r.startedAtMillis);
            return;
        }
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("can't create " + dir);
        File target = fileOf(r.startedAtMillis);
        File tmp = new File(dir, target.getName() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(r.toText());
        }
        // One step that replaces the old file, so there is never a moment without a complete version.
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    /** All sessions, newest first. Unreadable files are skipped. */
    public synchronized List<SessionRecord> list() {
        List<SessionRecord> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            String n = f.getName();
            if (!n.startsWith(PREFIX) || !n.endsWith(SUFFIX)) continue;
            try {
                SessionRecord r = SessionRecord.fromText(read(f));
                if (r != null) out.add(r);
            } catch (IOException e) {
                // one broken file must not hide the rest of the history
            }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.startedAtMillis, a.startedAtMillis));
        return out;
    }

    public synchronized void delete(long startedAtMillis) {
        File f = fileOf(startedAtMillis);
        if (f.exists() && !f.delete()) f.deleteOnExit();
    }

    private File fileOf(long startedAtMillis) {
        return new File(dir, PREFIX + startedAtMillis + SUFFIX);
    }

    private static String read(File f) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }
}
