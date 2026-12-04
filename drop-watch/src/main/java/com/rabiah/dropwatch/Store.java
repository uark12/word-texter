package com.rabiah.dropwatch;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** The watch list, per-shop memory and the activity log, all kept in SharedPreferences. */
public final class Store {
    /** A single product page on a Shopify shop: one-tap BUY goes straight to checkout. */
    public static final String TYPE_PRODUCT = "product";
    /** A whole Shopify shop, filtered by keywords: alerts for new listings and restocks. */
    public static final String TYPE_SHOP = "shop";
    /** Any other page (Pokemon Center, Smyths, Argos...): judged by text on the page. */
    public static final String TYPE_PAGE = "page";

    public static final int LEVEL_WAITING = 0, LEVEL_LIVE = 1, LEVEL_PROBLEM = 2;

    private static final int MAX_LOG_LINES = 400;

    public interface Mutator { void apply(JSONObject w) throws Exception; }

    private Store() {}

    public static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    // ---- on/off ----
    public static boolean running(Context c) { return prefs(c).getBoolean("running", false); }
    public static void setRunning(Context c, boolean on) { prefs(c).edit().putBoolean("running", on).apply(); }

    // ---- speed settings ----
    /** Open checkout by itself the moment something drops. */
    public static boolean autoOpen(Context c) { return prefs(c).getBoolean("auto_open", true); }
    /** Add ?payment=shop_pay to Shopify checkout links. */
    public static boolean shopPay(Context c) { return prefs(c).getBoolean("shop_pay", true); }
    /** Open links in Chrome (where the user is signed in) rather than another browser. */
    public static boolean useChrome(Context c) { return prefs(c).getBoolean("use_chrome", true); }
    public static void setFlag(Context c, String key, boolean on) { prefs(c).edit().putBoolean(key, on).apply(); }

    /** How long around a set drop time to check at top speed. */
    public static final long BURST_BEFORE_MS = 30_000, BURST_AFTER_MS = 15 * 60_000;

    // ---- watches ----
    public static synchronized List<JSONObject> watches(Context c) {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("watches", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i));
        } catch (Exception ignored) {}
        return out;
    }

    private static void save(Context c, List<JSONObject> list) {
        JSONArray a = new JSONArray();
        for (JSONObject o : list) a.put(o);
        prefs(c).edit().putString("watches", a.toString()).apply();
    }

    public static synchronized JSONObject find(Context c, int id) {
        for (JSONObject o : watches(c)) if (o.optInt("id") == id) return o;
        return null;
    }

    public static synchronized void put(Context c, JSONObject w) {
        List<JSONObject> list = watches(c);
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).optInt("id") == w.optInt("id")) { list.set(i, w); replaced = true; }
        }
        if (!replaced) list.add(w);
        save(c, list);
    }

    /** Read-modify-write one watch. Does nothing if it was deleted meanwhile. */
    public static synchronized void update(Context c, int id, Mutator m) {
        List<JSONObject> list = watches(c);
        for (JSONObject w : list) {
            if (w.optInt("id") == id) {
                try { m.apply(w); } catch (Exception ignored) {}
                save(c, list);
                return;
            }
        }
    }

    public static synchronized void remove(Context c, int id) {
        List<JSONObject> list = watches(c);
        for (int i = list.size() - 1; i >= 0; i--) if (list.get(i).optInt("id") == id) list.remove(i);
        save(c, list);
        prefs(c).edit().remove("shop_" + id).apply();
    }

    public static synchronized int nextId(Context c) {
        int id = prefs(c).getInt("next_id", 1);
        prefs(c).edit().putInt("next_id", id + 1).apply();
        return id;
    }

    // ---- shop memory: which listings we've already seen, and whether each was buyable ----
    public static synchronized JSONObject shopMemory(Context c, int id) {
        try { return new JSONObject(prefs(c).getString("shop_" + id, "{}")); }
        catch (Exception e) { return new JSONObject(); }
    }

    public static synchronized void saveShopMemory(Context c, int id, JSONObject mem) {
        prefs(c).edit().putString("shop_" + id, mem.toString()).apply();
    }

    // ---- log ----
    public static synchronized void log(Context c, String line) {
        String stamp = new SimpleDateFormat("dd MMM HH:mm:ss", Locale.UK).format(new Date());
        String all = stamp + "  " + line + "\n" + prefs(c).getString("log", "");
        String[] lines = all.split("\n");
        if (lines.length > MAX_LOG_LINES) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < MAX_LOG_LINES; i++) sb.append(lines[i]).append('\n');
            all = sb.toString();
        }
        prefs(c).edit().putString("log", all).apply();
    }

    public static String logText(Context c) { return prefs(c).getString("log", ""); }
    public static void clearLog(Context c) { prefs(c).edit().putString("log", "").apply(); }
}
