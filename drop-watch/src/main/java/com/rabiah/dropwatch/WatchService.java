package com.rabiah.dropwatch;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Keeps checking every watch on its own timer while the screen is off.
 * Runs as a foreground service (the quiet "Drop Watch is watching" notification).
 */
public class WatchService extends Service {
    private static final int FG_ID = 1;

    public static volatile boolean alive;

    private ScheduledExecutorService ticker;
    private ExecutorService pool;
    private final Map<Integer, Long> nextDue = new ConcurrentHashMap<>();
    private final Map<Integer, Integer> count = new ConcurrentHashMap<>();
    private final Random rnd = new Random();
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private long lastNotifUpdate;

    public static void start(Context c) {
        Intent i = new Intent(c, WatchService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, WatchService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        alive = true;
        goForeground("Starting…");

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DropWatch:checks");
            wake.setReferenceCounted(false);
            wake.acquire();
        }
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "DropWatch:wifi");
            wifi.setReferenceCounted(false);
            wifi.acquire();
        }

        pool = Executors.newFixedThreadPool(4);
        ticker = Executors.newSingleThreadScheduledExecutor();
        ticker.scheduleWithFixedDelay(this::tick, 0, 1, TimeUnit.SECONDS);
        Store.log(this, "▶️ Watching started");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        goForeground("Watching " + activeCount() + " item(s)");
        return START_STICKY;
    }

    private void goForeground(String text) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(FG_ID, Alerts.watching(this, text), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(FG_ID, Alerts.watching(this, text));
        }
    }

    private int activeCount() {
        int n = 0;
        for (JSONObject w : Store.watches(this)) if (!w.optBoolean("paused")) n++;
        return n;
    }

    /** Runs once a second: starts a check for every watch whose timer is up. */
    private void tick() {
        try {
            long now = System.currentTimeMillis();
            List<JSONObject> ws = Store.watches(this);
            int active = 0;
            for (JSONObject w : ws) {
                if (w.optBoolean("paused")) continue;
                active++;
                int id = w.optInt("id");
                boolean page = Store.TYPE_PAGE.equals(w.optString("type"));

                // Set drop time: warn a minute before, open the page at the time (non-Shopify
                // shops), and check at top speed from 30s before until 15 minutes after.
                long dropAt = w.optLong("dropAt", 0);
                boolean burst = false;
                if (dropAt > 0) {
                    burst = now >= dropAt - Store.BURST_BEFORE_MS && now <= dropAt + Store.BURST_AFTER_MS;
                    if (!w.optBoolean("warned") && now >= dropAt - 60_000 && now < dropAt) {
                        Store.update(this, id, x -> x.put("warned", true));
                        Alerts.reminder(this, w);
                        Store.log(this, "⏰ Drop in 1 minute: " + Runner.label(w));
                    }
                    if (!w.optBoolean("dropOpened") && now >= dropAt && now < dropAt + 5 * 60_000) {
                        Store.update(this, id, x -> x.put("dropOpened", true));
                        if (page) Alerts.dropTime(this, w);
                        Store.log(this, "⏰ Drop time: " + Runner.label(w));
                    }
                    if (burst) {
                        Long due = nextDue.get(id);
                        long fast = (page ? 10 : 2) * 1000L;
                        if (due != null && due - now > fast) nextDue.put(id, now); // speed up straight away
                    }
                }

                Long due = nextDue.get(id);
                if (due != null && now < due) continue;
                long back = w.optLong("backoffUntil", 0);
                // during a drop, a shop that pushes back gets at most a 20s breather
                if (burst) back = Math.min(back, w.optLong("lastChecked", 0) + 20_000);
                if (now < back) continue;
                if (Runner.isBusy(id)) continue;

                int n = count.merge(id, 1, Integer::sum);
                boolean deep = n % 6 == 0;
                int min = page ? 30 : 5;
                long interval = burst
                        ? (page ? 10_000L : 2_000L)
                        : Math.max(min, w.optInt("interval", 10)) * 1000L;
                // a little random spread so checks don't look robotic or bunch up
                nextDue.put(id, now + (long) (interval * (0.85 + 0.3 * rnd.nextDouble())));
                pool.execute(() -> {
                    try { Runner.run(this, id, deep); }
                    catch (Throwable t) { Store.log(this, "⚠️ Check crashed: " + t); }
                });
            }
            if (now - lastNotifUpdate > 5000) {
                lastNotifUpdate = now;
                String time = new SimpleDateFormat("HH:mm:ss", Locale.UK).format(new Date(now));
                NotificationManager nm = getSystemService(NotificationManager.class);
                if (nm != null) {
                    nm.notify(FG_ID, Alerts.watching(this, "Watching " + active + " item(s) · " + time));
                }
            }
        } catch (Throwable t) {
            // never let the ticker die
        }
    }

    @Override
    public void onDestroy() {
        alive = false;
        if (ticker != null) ticker.shutdownNow();
        if (pool != null) pool.shutdownNow();
        if (wake != null && wake.isHeld()) wake.release();
        if (wifi != null && wifi.isHeld()) wifi.release();
        Store.log(this, "⏹️ Watching stopped");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
