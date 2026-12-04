package com.rabiah.dropwatch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;

/** Notification channels, the "watching" notification and the loud drop alert. */
public final class Alerts {
    private Alerts() {}

    static final String CH_DROP = "drop_alarm_v1";
    static final String CH_SERVICE = "watching_v1";

    public static void ensureChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null || nm.getNotificationChannel(CH_DROP) != null) return;

        NotificationChannel drop = new NotificationChannel(CH_DROP, "Drop alerts",
                NotificationManager.IMPORTANCE_HIGH);
        drop.setDescription("Loud alert with a BUY button when something you're watching goes live");
        Uri sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (sound == null) sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        drop.setSound(sound, aa);
        drop.enableVibration(true);
        drop.setVibrationPattern(new long[]{0, 700, 250, 700, 250, 700, 250, 700});
        drop.enableLights(true);
        drop.setLightColor(0xFFFF0000);
        drop.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);

        NotificationChannel svc = new NotificationChannel(CH_SERVICE, "Watching in the background",
                NotificationManager.IMPORTANCE_LOW);
        svc.setDescription("Quiet notification that keeps Drop Watch checking while the screen is off");
        svc.setShowBadge(false);

        nm.createNotificationChannel(drop);
        nm.createNotificationChannel(svc);
    }

    static Notification watching(Context c, String text) {
        ensureChannels(c);
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(c, CH_SERVICE)
                .setSmallIcon(android.R.drawable.ic_popup_sync)
                .setContentTitle("Drop Watch is watching")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .build();
    }

    static void drop(Context c, Checker.Alert a) {
        ensureChannels(c);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;

        PendingIntent buy = PendingIntent.getActivity(c, a.notifId * 2, view(a.buyUrl),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String openUrl = a.openUrl == null || a.openUrl.isEmpty() ? a.buyUrl : a.openUrl;
        PendingIntent open = PendingIntent.getActivity(c, a.notifId * 2 + 1, view(openUrl),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder b = new Notification.Builder(c, CH_DROP)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(a.title)
                .setContentText(a.text)
                .setStyle(new Notification.BigTextStyle().bigText(a.text))
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(0xFFD32F2F)
                .setAutoCancel(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setContentIntent(buy)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(c, android.R.drawable.ic_menu_send), a.buyLabel, buy).build());
        if (!openUrl.equals(a.buyUrl)) {
            b.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(c, android.R.drawable.ic_menu_view), "View product", open).build());
        }
        Notification n = b.build();
        n.flags |= Notification.FLAG_INSISTENT; // keeps ringing until you look at it
        try {
            nm.notify(a.notifId, n);
        } catch (SecurityException e) {
            Store.log(c, "⚠️ Couldn't show an alert: notifications are turned off for Drop Watch");
        }
    }

    static Intent view(String url) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    static void test(Context c, org.json.JSONObject w) {
        Checker.Alert a = new Checker.Alert();
        a.title = "TEST: " + Runner.label(w);
        String target = w.optString("buyUrl", w.optString("url"));
        boolean cart = target.contains("/cart/");
        a.text = cart
                ? "This is what a drop alert looks like. BUY goes straight to checkout at " + Rules.host(target)
                  + ". If it's sold out right now the shop will say so; that's fine for a test."
                : "This is what a drop alert looks like. The button opens " + Rules.host(target) + ".";
        a.buyUrl = target;
        a.openUrl = w.optString("url");
        a.buyLabel = cart ? "BUY NOW" : "OPEN";
        a.notifId = w.optInt("id") * 1000 + 998;
        drop(c, a);
    }
}
