package com.rabiah.dropwatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Restarts watching after the phone reboots (or the app updates) if it was switched on. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Store.running(context)) return;
        try {
            WatchService.start(context);
        } catch (Exception e) {
            Store.log(context, "⚠️ Couldn't restart watching after reboot. Open Drop Watch to start it again.");
        }
    }
}
