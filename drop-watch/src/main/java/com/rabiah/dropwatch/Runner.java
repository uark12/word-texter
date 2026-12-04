package com.rabiah.dropwatch;

import android.content.Context;

import org.json.JSONObject;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Runs one check for one watch, saves the result and fires any alerts. */
public final class Runner {
    private Runner() {}

    private static final Set<Integer> busy = ConcurrentHashMap.newKeySet();

    public static boolean isBusy(int id) { return busy.contains(id); }

    /** Returns false if a check for this watch was already running. Call off the main thread. */
    public static boolean run(Context ctx, int id, boolean deep) {
        if (!busy.add(id)) return false;
        try {
            JSONObject w = Store.find(ctx, id);
            if (w == null) return true;
            Checker.Result r = Checker.check(ctx, w, deep);
            long now = System.currentTimeMillis();

            Store.update(ctx, id, x -> {
                x.put("lastChecked", now);
                x.put("status", r.status);
                x.put("level", r.level);
                if (r.blocked) {
                    int fails = x.optInt("fails", 0) + 1;
                    x.put("fails", fails);
                    // 30s, 60s, 2m, 4m, 8m, then 10m max between tries while blocked
                    long wait = Math.min(600_000L, 15_000L << Math.min(fails, 6));
                    x.put("backoffUntil", now + wait);
                } else {
                    x.put("fails", 0);
                    x.put("backoffUntil", 0);
                }
                if (r.availKnown) x.put("wasAvailable", r.available);
                if (!r.error && !r.blocked) x.put("wasQueue", r.queue);
                if (r.buyUrl != null) x.put("buyUrl", r.buyUrl);
                if (r.title != null && !r.title.isEmpty() && x.optString("name").isEmpty()) x.put("name", r.title);
            });

            JSONObject before = w;
            if (r.blocked && before.optInt("fails", 0) == 0) Store.log(ctx, "⚠️ " + label(before) + ": " + r.status);
            if (r.error && !before.optString("status").equals(r.status)) Store.log(ctx, "⚠️ " + label(before) + ": " + r.status);

            for (Checker.Alert a : r.alerts) {
                Alerts.drop(ctx, a);
                Store.log(ctx, "🚨 " + a.title + " | " + a.buyUrl);
            }
            return true;
        } finally {
            busy.remove(id);
        }
    }

    static String label(JSONObject w) {
        String n = w.optString("name");
        return n.isEmpty() ? Rules.host(w.optString("url")) : n;
    }
}
