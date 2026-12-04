package com.rabiah.dropwatch;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.os.Build;
import android.os.Bundle;
import android.view.WindowManager;

/**
 * Invisible screen launched by a drop alert: wakes the phone, asks you to unlock if needed,
 * then opens checkout and gets out of the way.
 */
public class OpenActivity extends Activity {
    static final String EXTRA_URL = "url";
    static final String EXTRA_NOTIF = "notif";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = getIntent().getStringExtra(EXTRA_URL);
        int notif = getIntent().getIntExtra(EXTRA_NOTIF, 0);
        if (url == null || url.isEmpty()) { finish(); return; }

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }

        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km != null && km.isKeyguardLocked()) {
            km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override public void onDismissSucceeded() { go(url, notif); }
                @Override public void onDismissError() { go(url, notif); }
                // Not unlocked (e.g. you're away): leave the alert ringing so you still hear it.
                @Override public void onDismissCancelled() { finish(); }
            });
        } else {
            go(url, notif);
        }
    }

    private void go(String url, int notif) {
        try {
            startActivity(Alerts.view(this, url));
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && notif != 0) nm.cancel(notif); // stop the ringing, you're on it
        } catch (Exception e) {
            Store.log(this, "⚠️ Couldn't open " + url + ": " + e.getMessage());
        }
        finish();
    }
}
