package com.benchwarmer.shots;

/**
 * Where the phone stands relative to the court. It's written into every recording so accuracy can
 * be measured PER placement (the same rules/model behave very differently from each one).
 *
 * An "enum" is a fixed list of allowed values - here exactly three.
 */
public enum CameraPosition {
    /**
     * On the court BEHIND the shooter, 30-50 degrees to the side of the line from the basket to mid-court,
     * about 7-11 m from the basket, looking at the shooter and the hoop: the angle the rules were tuned on
     * (the 2026-11-30 session). NOT behind the baseline.
     */
    BEHIND("behind", "behind-side"),
    /** On the sideline, looking across the court at the shooter and the rim. */
    SIDELINE("sideline", "sideline"),
    /** At half court on the centre line, looking toward the shooter (the rim is far away and small). */
    CENTER("center", "center (half court)");

    private final String tag;      // short, no commas: goes into the CSV header
    private final String label;    // for the screen

    CameraPosition(String tag, String label) {
        this.tag = tag;
        this.label = label;
    }

    public String tag() {
        return tag;
    }

    public String label() {
        return label;
    }

    /** The next position in the list, wrapping around (used by the camera button). */
    public CameraPosition next() {
        CameraPosition[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    /** Parses a saved tag; unknown or missing text gives BEHIND (the default). */
    public static CameraPosition fromTag(String tag) {
        for (CameraPosition p : values()) {
            if (p.tag.equals(tag)) return p;
        }
        return BEHIND;
    }
}
