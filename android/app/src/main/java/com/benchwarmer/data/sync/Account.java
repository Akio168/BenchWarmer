package com.benchwarmer.data.sync;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Who is signed in for the backup. SharedPreferences "account", which Android's own backup leaves out (res/xml).
 * The password is never kept, only the tokens Supabase gave for it.
 */
public final class Account {

    private final SharedPreferences prefs;

    public Account(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences("account", Context.MODE_PRIVATE);
    }

    public boolean signedIn() { return !userId().isEmpty(); }
    public String userId() { return prefs.getString("user", ""); }
    public String email() { return prefs.getString("email", ""); }
    /** The account this phone's history belongs to; kept after signing out. */
    public String backupUser() { return prefs.getString("backup_user", ""); }
    public void setBackupUser(String id) { prefs.edit().putString("backup_user", id).apply(); }
    public long lastBackup() { return prefs.getLong("last_backup", 0); }
    public void setLastBackup(long millis) { prefs.edit().putLong("last_backup", millis).apply(); }

    String accessToken() { return prefs.getString("access", ""); }
    String refreshToken() { return prefs.getString("refresh", ""); }
    long expiresAt() { return prefs.getLong("expires", 0); }

    void save(String access, String refresh, long expiresAtMillis, String userId, String email) {
        prefs.edit().putString("access", access).putString("refresh", refresh).putLong("expires", expiresAtMillis)
                .putString("user", userId).putString("email", email).apply();
    }

    public void signOut() {
        prefs.edit().remove("access").remove("refresh").remove("expires").remove("user").remove("email")
                .remove("last_backup").apply();
    }
}
