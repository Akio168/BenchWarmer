package com.benchwarmer.data;

import android.content.Context;
import android.content.SharedPreferences;

/** Keeps the {@link PlayerProfile} on the phone (SharedPreferences: Android's small key-value file). */
public final class PlayerStore {

    private final SharedPreferences prefs;

    public PlayerStore(Context context) {
        prefs = context.getSharedPreferences("player", Context.MODE_PRIVATE);
    }

    public PlayerProfile load() {
        return new PlayerProfile(prefs.getString("name", ""), prefs.getInt("number", -1),
                prefs.getString("position", ""), prefs.getInt("height", 0));
    }

    public void save(PlayerProfile p) {
        save(p, System.currentTimeMillis());
    }

    /** With the time of the change; a card from the backup keeps its own. */
    public void save(PlayerProfile p, long updated) {
        prefs.edit().putString("name", p.name).putInt("number", p.number).putString("position", p.position)
                .putInt("height", p.heightCm).putLong("updated", updated).apply();
    }

    public long updated() { return prefs.getLong("updated", 0); }

    /** True once the player card sheet has been offered, so it only pops up by itself the first time. */
    public boolean wasAsked() { return prefs.getBoolean("asked", false); }

    public void setAsked() { prefs.edit().putBoolean("asked", true).apply(); }
}
