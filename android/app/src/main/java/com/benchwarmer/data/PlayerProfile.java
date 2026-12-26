package com.benchwarmer.data;

/** What the player told the app about themselves. Everything is optional. Plain Java; stored by {@link PlayerStore}. */
public final class PlayerProfile {

    public static final String[] POSITIONS = {"Guard", "Wing", "Big"};

    public final String name;          // "" = not given
    public final int number;           // jersey number 0-99, or -1 = not given
    public final String position;      // one of POSITIONS, or ""
    public final int heightCm;         // 0 = not given

    public PlayerProfile(String name, int number, String position, int heightCm) {
        this.name = name == null ? "" : name.trim();
        this.number = number >= 0 && number <= 99 ? number : -1;
        this.position = isPosition(position) ? position : "";
        this.heightCm = heightCm >= 100 && heightCm <= 250 ? heightCm : 0;       // anything else is a typing mistake
    }

    private static boolean isPosition(String p) {
        for (String s : POSITIONS) if (s.equals(p)) return true;
        return false;
    }

    /** Reads a number the user typed; {@code fallback} when the box is empty or not a number. */
    public static int parse(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public boolean isEmpty() {
        return name.isEmpty() && number < 0 && position.isEmpty() && heightCm == 0;
    }

    /** "Wing · 178 cm", leaving out what was not given. */
    public String detail() {
        String h = heightCm > 0 ? heightCm + " cm" : "";
        if (position.isEmpty()) return h;
        return h.isEmpty() ? position : position + " \u00B7 " + h;
    }
}
