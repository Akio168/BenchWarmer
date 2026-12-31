package com.benchwarmer;

import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.benchwarmer.data.sync.Account;
import com.benchwarmer.data.sync.SupabaseClient;
import com.benchwarmer.data.sync.SyncManager;
import com.benchwarmer.ui.Appearance;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;

/** Sign in to back up the history, see when it last worked, back up now or sign out. */
public class AccountActivity extends AppCompatActivity {

    private Account account;
    private TextView status;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_account);
        Appearance.matchSystemBars(this);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.accountRoot), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        account = new Account(this);
        status = findViewById(R.id.status);
        findViewById(R.id.signIn).setOnClickListener(v -> submit(false));
        findViewById(R.id.signUp).setOnClickListener(v -> submit(true));
        findViewById(R.id.backUp).setOnClickListener(v -> backUp());
        findViewById(R.id.signOut).setOnClickListener(v -> {
            account.signOut();
            show("");
        });
        show("");
        backUpIfMine();
    }

    /** @param message shown instead of the usual status line when not empty */
    private void show(String message) {
        boolean in = account.signedIn();
        findViewById(R.id.signInForm).setVisibility(in ? View.GONE : View.VISIBLE);
        findViewById(R.id.signedIn).setVisibility(in ? View.VISIBLE : View.GONE);
        String text = message;
        if (text.isEmpty() && !in) text = "Not signed in. Your history stays on this phone.";
        else if (text.isEmpty()) text = account.email() + " \u00B7 " + (account.lastBackup() == 0 ? "Not backed up yet"
                : "Backed up " + DateUtils.getRelativeTimeSpanString(account.lastBackup(), System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS));
        status.setText(text);
    }

    private void submit(boolean create) {
        String email = ((EditText) findViewById(R.id.email)).getText().toString().trim();
        String password = ((EditText) findViewById(R.id.password)).getText().toString();
        if (email.isEmpty() || password.length() < 6) {
            show("Enter your email and a password of at least 6 characters.");
            return;
        }
        show(create ? "Creating the account\u2026" : "Signing in\u2026");
        SyncManager.execute(() -> {                               // network: never on the screen's own thread
            try {
                SupabaseClient client = new SupabaseClient(account);
                if (create) client.signUp(email, password);
                else client.signIn(email, password);
                runOnUiThread(() -> {
                    if (create) show("Open the link in the email we sent, then sign in here. The page it opens may not load; that is fine.");
                    else signedIn();
                });
            } catch (IOException | RuntimeException e) {
                String why = SyncManager.describe(e);
                runOnUiThread(() -> show(why));
            }
        });
    }

    private void signedIn() {
        if (isFinishing() || isDestroyed()) return;
        ((EditText) findViewById(R.id.password)).setText("");
        show("");
        if (account.backupUser().isEmpty()) {
            account.setBackupUser(account.userId());
            backUp();
        } else {
            backUpIfMine();
        }
    }

    /** This phone's history goes to another account only when the player says so. */
    private void backUpIfMine() {
        if (!account.signedIn()) return;
        if (account.userId().equals(account.backupUser())) {
            backUp();
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Add the history on this phone to this account?")
                .setMessage("It was backed up to a different account before.")
                .setCancelable(false)
                .setPositiveButton("Add", (d, w) -> {
                    account.setBackupUser(account.userId());
                    backUp();
                })
                .setNegativeButton("Cancel", (d, w) -> {
                    account.signOut();
                    show("");
                })
                .show();
    }

    private void backUp() {
        show("Backing up\u2026");
        SyncManager.run(this, (error, changed) -> {
            if (!isDestroyed()) show(error.isEmpty() ? "" : "Not backed up: " + error);
        });
    }
}
