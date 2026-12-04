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
import android.os.Build;
import android.provider.Settings;

/** Notification channels, the "watching" notification, the loud drop alert and auto-open. */
public final class Alerts {
    private Alerts() {}

    static final String CH_DROP = "drop_alarm_v1";
    static final String CH_SERVICE = "watching_v1";
    static final String CHROME = "com.android.chrome";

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

    // ------------------------------------------------------------------ permissions for auto-open

    /** "Display over other apps": lets the app open checkout even while you're in another app. */
    static boolean canOpenFromBackground(Context c) {
        return Settings.canDrawOverlays(c);
    }

    /** Android 14+: the permission to light up the screen with an alert. */
    static boolean canUseFullScreen(Context c) {
        if (Build.VERSION.SDK_INT < 34) return true;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        return nm == null || nm.canUseFullScreenIntent();
    }

    static boolean hasChrome(Context c) {
        try {
            c.getPackageManager().getPackageInfo(CHROME, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ alerts

    /** The link the BUY button and auto-open actually use (adds Shop Pay if switched on). */
    static String finalBuyUrl(Context c, String buyUrl) {
        return Store.shopPay(c) ? Rules.withShopPay(buyUrl) : buyUrl;
    }

    static void drop(Context c, Checker.Alert a) {
        ensureChannels(c);
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;

        String buyUrl = finalBuyUrl(c, a.buyUrl);
        PendingIntent buy = PendingIntent.getActivity(c, a.notifId * 4, view(c, buyUrl),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String openUrl = a.openUrl == null || a.openUrl.isEmpty() ? a.buyUrl : a.openUrl;
        PendingIntent open = PendingIntent.getActivity(c, a.notifId * 4 + 1, view(c, openUrl),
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

        // Auto-open: straight away if allowed to open over other apps, otherwise light up the
        // screen with a full-screen alert that opens the link as soon as the phone is unlocked.
        boolean openedNow = false;
        if (a.autoOpen && Store.autoOpen(c)) {
            if (canOpenFromBackground(c)) {
                try {
                    c.startActivity(view(c, buyUrl));
                    openedNow = true;
                } catch (Exception e) {
                    Store.log(c, "⚠️ Couldn't open checkout by itself: " + e.getMessage());
                }
            }
            if (!openedNow) {
                Intent fs = new Intent(c, OpenActivity.class)
                        .putExtra(OpenActivity.EXTRA_URL, buyUrl)
                        .putExtra(OpenActivity.EXTRA_NOTIF, a.notifId)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent fsPi = PendingIntent.getActivity(c, a.notifId * 4 + 2, fs,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
                b.setFullScreenIntent(fsPi, true);
            }
        }

        Notification n = b.build();
        if (a.insistent) n.flags |= Notification.FLAG_INSISTENT; // keeps ringing until you look at it
        try {
            nm.notify(a.notifId, n);
        } catch (SecurityException e) {
            Store.log(c, "⚠️ Couldn't show an alert: notifications are turned off for Drop Watch");
        }
    }

    /** Opens a link, in Chrome if that setting is on and Chrome is installed. */
    static Intent view(Context c, String url) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Store.useChrome(c) && hasChrome(c)) i.setPackage(CHROME);
        return i;
    }

    /** One minute before a set drop time. */
    static void reminder(Context c, org.json.JSONObject w) {
        Checker.Alert a = new Checker.Alert();
        a.title = "DROP IN 1 MINUTE: " + Runner.label(w);
        a.text = "Get ready. Checking every 2 seconds from now"
                + (Store.TYPE_PAGE.equals(w.optString("type")) ? ", and the page opens by itself at the drop time." : ".");
        a.buyUrl = w.optString("url");
        a.openUrl = a.buyUrl;
        a.buyLabel = "OPEN PAGE";
        a.autoOpen = false;
        a.insistent = false;
        a.notifId = w.optInt("id") * 1000 + 997;
        drop(c, a);
    }

    /** At the set drop time, for shops without one-tap checkout: open the page so you're first in. */
    static void dropTime(Context c, org.json.JSONObject w) {
        Checker.Alert a = new Checker.Alert();
        a.title = "DROP TIME: " + Runner.label(w);
        a.text = "It's the drop time. Opening " + Rules.host(w.optString("url")) + " now. Refresh if it isn't live yet.";
        a.buyUrl = w.optString("url");
        a.openUrl = a.buyUrl;
        a.buyLabel = "OPEN PAGE";
        a.notifId = w.optInt("id") * 1000 + 996;
        drop(c, a);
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
