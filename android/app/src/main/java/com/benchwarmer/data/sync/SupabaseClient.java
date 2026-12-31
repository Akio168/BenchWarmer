package com.benchwarmer.data.sync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** The few calls to Supabase the backup needs, over plain HTTP. Call it from SyncManager's thread only. */
public final class SupabaseClient {

    /** The saved sign-in no longer works: the user has to type the password again. */
    public static final class SignedOut extends IOException {
        SignedOut() { super("Please sign in again"); }
    }

    private final Account account;

    public SupabaseClient(Account account) { this.account = account; }

    public void signIn(String email, String password) throws IOException {
        keep(json(call("POST", "/auth/v1/token?grant_type=password", null, null, credentials(email, password))));
    }

    /** The account works after the link in the confirmation email has been opened. */
    public void signUp(String email, String password) throws IOException {
        call("POST", "/auth/v1/signup", null, null, credentials(email, password));
    }

    public JSONArray select(String table, String orderBy) throws IOException {
        JSONArray all = new JSONArray();
        for (int from = 0; ; from += 1000) {
            String body = call("GET", "/rest/v1/" + table + "?select=*&order=" + orderBy + "&limit=1000&offset=" + from, token(), null, null);
            try {
                JSONArray page = new JSONArray(body);
                for (int i = 0; i < page.length(); i++) all.put(page.get(i));
                if (page.length() < 1000) return all;
            } catch (JSONException e) { throw new IOException("unreadable answer", e); }
        }
    }

    public void upsert(String table, String onConflict, JSONArray rows) throws IOException {
        if (rows.length() == 0) return;
        call("POST", "/rest/v1/" + table + "?on_conflict=" + onConflict, token(),
                "resolution=merge-duplicates,return=minimal", rows.toString());
    }

    private String token() throws IOException {
        if (!account.signedIn()) throw new SignedOut();
        if (System.currentTimeMillis() > account.expiresAt() - 60_000) {
            try {
                keep(json(call("POST", "/auth/v1/token?grant_type=refresh_token", null, null,
                        new JSONObject().put("refresh_token", account.refreshToken()).toString())));
            } catch (JSONException e) {
                throw new IOException(e);
            } catch (HttpError e) {
                if (e.status == 400 || e.status == 401) { account.signOut(); throw new SignedOut(); }
                throw e;
            }
        }
        return account.accessToken();
    }

    private void keep(JSONObject a) throws IOException {
        try {
            JSONObject user = a.getJSONObject("user");
            account.save(a.getString("access_token"), a.getString("refresh_token"),
                    System.currentTimeMillis() + a.getLong("expires_in") * 1000, user.getString("id"), user.getString("email"));
        } catch (JSONException e) { throw new IOException("unreadable sign-in answer", e); }
    }

    private static String credentials(String email, String password) throws IOException {
        try {
            return new JSONObject().put("email", email).put("password", password).toString();
        } catch (JSONException e) { throw new IOException(e); }
    }

    private static JSONObject json(String body) throws IOException {
        try { return new JSONObject(body); } catch (JSONException e) { throw new IOException("unreadable answer", e); }
    }

    static final class HttpError extends IOException {
        final int status;
        HttpError(int status, String message) { super(message); this.status = status; }
    }

    private static String call(String method, String path, String token, String prefer, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(SupabaseConfig.URL + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(10_000);
            c.setReadTimeout(20_000);
            c.setRequestProperty("apikey", SupabaseConfig.KEY);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (prefer != null) c.setRequestProperty("Prefer", prefer);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int status = c.getResponseCode();
            InputStream in = status < 400 ? c.getInputStream() : c.getErrorStream();
            String text = in == null ? "" : readAll(in);
            if (status >= 400) throw new HttpError(status, errorText(text, status));
            return text;
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream i = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            for (int n; (n = i.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private static String errorText(String body, int status) {
        try {
            JSONObject o = new JSONObject(body);
            for (String key : new String[]{"msg", "error_description", "message"}) if (o.has(key)) return o.getString(key);
        } catch (JSONException ignored) {
            // not JSON: the status is all there is
        }
        return "Server error " + status;
    }
}
