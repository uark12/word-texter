package com.rabiah.dropwatch;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Fetches a shop page and decides whether something has gone live. */
public final class Checker {
    private Checker() {}

    static final String UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    // ------------------------------------------------------------------ results

    public static final class Alert {
        public String title, text, buyUrl, openUrl, buyLabel = "BUY NOW";
        public int notifId;
        /** Open the BUY link by itself (if the user has auto-open on). */
        public boolean autoOpen = true;
        /** Keep ringing until looked at. */
        public boolean insistent = true;
    }

    public static final class Result {
        public String status = "";
        public int level = Store.LEVEL_WAITING;
        public boolean blocked, error, queue;
        public boolean availKnown, available;
        public String title, buyUrl;
        public final List<Alert> alerts = new ArrayList<>();

        static Result problem(String status, boolean blocked) {
            Result r = new Result();
            r.status = status;
            r.level = Store.LEVEL_PROBLEM;
            r.blocked = blocked;
            r.error = !blocked;
            return r;
        }
    }

    // ------------------------------------------------------------------ http

    static final class Http {
        int code;
        String body = "";
        String finalUrl = "";
    }

    static Http get(String url, boolean json) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(true);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", json
                ? "application/json,text/javascript,*/*;q=0.8"
                : "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        c.setRequestProperty("Accept-Language", "en-GB,en;q=0.9");
        try {
            Http h = new Http();
            h.code = c.getResponseCode();
            InputStream in = h.code >= 400 ? c.getErrorStream() : c.getInputStream();
            h.body = in == null ? "" : read(in, 4_000_000);
            h.finalUrl = String.valueOf(c.getURL());
            return h;
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in, int max) throws IOException {
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = s.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > max) break;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static boolean isJson(Http h) {
        String b = h.body.trim();
        return h.code == 200 && b.startsWith("{");
    }

    // ------------------------------------------------------------------ add a watch

    /**
     * Works out what kind of watch a link should be. Returns a partly filled watch
     * (type, url, origin, handle, variant, name) or throws with a message for the user.
     */
    public static JSONObject detect(String pasted, String keywords) throws Exception {
        String url = Rules.extractUrl(pasted);
        if (url.isEmpty()) throw new Exception("That doesn't look like a web link.");
        URL u = new URL(url);
        String origin = u.getProtocol() + "://" + u.getHost();
        JSONObject w = new JSONObject();
        w.put("url", url);
        w.put("origin", origin);

        String handle = Rules.productHandle(u.getPath());
        if (handle != null && keywords.isEmpty()) {
            try {
                Http h = get(origin + "/products/" + handle + ".js", true);
                if (isJson(h)) {
                    JSONObject p = new JSONObject(h.body);
                    if (p.has("variants")) {
                        w.put("type", Store.TYPE_PRODUCT);
                        w.put("handle", handle);
                        w.put("variant", Rules.variantId(u.getQuery()));
                        w.put("name", p.optString("title"));
                        return w;
                    }
                }
            } catch (Exception ignored) {}
        }

        if (!keywords.isEmpty()) {
            Http h;
            try { h = get(origin + "/products.json?limit=1", true); }
            catch (Exception e) { throw new Exception("Couldn't reach " + Rules.host(origin) + ": " + e.getMessage()); }
            if (isJson(h) && new JSONObject(h.body).has("products")) {
                w.put("type", Store.TYPE_SHOP);
                w.put("url", origin);
                w.put("keywords", keywords);
                return w;
            }
            throw new Exception(Rules.host(origin) + " doesn't allow whole-shop keyword watching. "
                    + "Clear the keywords and paste a product link instead.");
        }

        w.put("type", Store.TYPE_PAGE);
        return w;
    }

    // ------------------------------------------------------------------ check

    public static Result check(Context ctx, JSONObject w, boolean deep) {
        try {
            switch (w.optString("type")) {
                case Store.TYPE_PRODUCT: return checkProduct(w);
                case Store.TYPE_SHOP: return checkShop(ctx, w, deep);
                default: return checkPage(w);
            }
        } catch (java.net.SocketTimeoutException e) {
            return Result.problem("Shop didn't answer in time (busy or your signal dropped)", false);
        } catch (java.net.UnknownHostException e) {
            return Result.problem("No internet connection", false);
        } catch (Exception e) {
            return Result.problem("Error: " + e.getClass().getSimpleName() + " " + e.getMessage(), false);
        }
    }

    private static String name(JSONObject w) {
        String n = w.optString("name");
        return n.isEmpty() ? Rules.host(w.optString("url")) : n;
    }

    /** One Shopify product: reads /products/handle.js, which says which variants can be bought. */
    private static Result checkProduct(JSONObject w) throws Exception {
        String origin = w.getString("origin");
        Http h = get(origin + "/products/" + w.getString("handle") + ".js", true);
        if (Rules.looksBlocked(h.code, h.body)) return Result.problem("Shop is blocking checks right now (HTTP " + h.code + "), backing off", true);
        if (h.code == 404) return Result.problem("Product page has gone (404). It may have been renamed: re-add it", false);
        if (!isJson(h)) return Result.problem("Unexpected answer from shop (HTTP " + h.code + ")", false);

        JSONObject p = new JSONObject(h.body);
        JSONArray vs = p.optJSONArray("variants");
        if (vs == null || vs.length() == 0) return Result.problem("Product has no options listed yet", false);

        long want = w.optLong("variant", 0);
        JSONObject chosen = null, firstAvail = null;
        for (int i = 0; i < vs.length(); i++) {
            JSONObject v = vs.getJSONObject(i);
            if (want != 0 && v.optLong("id") == want) chosen = v;
            if (firstAvail == null && v.optBoolean("available")) firstAvail = v;
        }
        if (chosen == null) chosen = firstAvail != null ? firstAvail : vs.getJSONObject(0);
        boolean inStock = chosen.optBoolean("available");
        double max = w.optDouble("maxPrice", 0);
        double each = chosen.optLong("price") / 100.0;
        boolean tooDear = inStock && max > 0 && each > max + 0.001;
        boolean avail = inStock && !tooDear;

        Result r = new Result();
        r.title = p.optString("title");
        r.availKnown = true;
        r.available = avail;
        int qty = Math.max(1, w.optInt("qty", 1));
        r.buyUrl = origin + "/cart/" + chosen.optLong("id") + ":" + qty;
        String price = Rules.pence(chosen.optLong("price"));
        r.status = avail ? "IN STOCK at " + price + ". Tap BUY"
                : tooDear ? "In stock but " + price + ", over your " + Rules.money(max) + " max. Waiting for a cheaper price"
                : "Sold out / not live yet (" + price + ")";
        r.level = avail ? Store.LEVEL_LIVE : Store.LEVEL_WAITING;

        if (avail && !w.optBoolean("wasAvailable", false)) {
            Alert a = new Alert();
            a.title = "IN STOCK: " + name(w);
            a.text = price + " at " + Rules.host(origin) + " (qty " + qty + "). Tap BUY to go straight to checkout.";
            a.buyUrl = r.buyUrl;
            a.openUrl = w.optString("url");
            a.notifId = w.optInt("id") * 1000;
            r.alerts.add(a);
        }
        return r;
    }

    /** A whole Shopify shop: reads /products.json and looks for listings matching the keywords. */
    private static Result checkShop(Context ctx, JSONObject w, boolean deep) throws Exception {
        int id = w.optInt("id");
        String origin = w.getString("origin");
        String keywords = w.optString("keywords");
        int qty = Math.max(1, w.optInt("qty", 1));

        JSONObject mem = Store.shopMemory(ctx, id);
        boolean baseline = !mem.optBoolean("baseline", false);
        JSONObject seen = mem.optJSONObject("seen");
        if (seen == null) seen = new JSONObject();

        int pages = baseline ? 12 : deep ? 5 : 1;
        int matches = 0, inStock = 0, overMax = 0;
        double max = w.optDouble("maxPrice", 0);
        Result r = new Result();

        for (int page = 1; page <= pages; page++) {
            Http h = get(origin + "/products.json?limit=250&page=" + page, true);
            if (Rules.looksBlocked(h.code, h.body)) {
                if (page == 1) return Result.problem("Shop is blocking checks right now (HTTP " + h.code + "), backing off", true);
                break;
            }
            if (!isJson(h)) {
                if (page == 1) return Result.problem("Unexpected answer from shop (HTTP " + h.code + ")", false);
                break;
            }
            JSONArray prods = new JSONObject(h.body).optJSONArray("products");
            if (prods == null || prods.length() == 0) break;

            for (int i = 0; i < prods.length(); i++) {
                JSONObject prod = prods.getJSONObject(i);
                String title = prod.optString("title");
                if (!Rules.matchesKeywords(keywords, title)) continue;
                matches++;

                JSONArray vs = prod.optJSONArray("variants");
                JSONObject buyable = null, first = null;
                if (vs != null) {
                    for (int j = 0; j < vs.length(); j++) {
                        JSONObject v = vs.getJSONObject(j);
                        if (first == null) first = v;
                        if (buyable == null && v.optBoolean("available")) {
                            if (max > 0 && Rules.parsePrice(v.optString("price")) > max + 0.001) overMax++;
                            else buyable = v;
                        }
                    }
                }
                boolean avail = buyable != null;
                if (avail) inStock++;

                String pid = String.valueOf(prod.optLong("id"));
                boolean known = seen.has(pid);
                boolean wasAvail = seen.optBoolean(pid, false);
                seen.put(pid, avail);
                if (baseline) continue;

                boolean isNew = !known;
                boolean restock = known && avail && !wasAvail;
                if (!isNew && !restock) continue;

                JSONObject v = buyable != null ? buyable : first;
                String productUrl = origin + "/products/" + prod.optString("handle");
                Alert a = new Alert();
                a.openUrl = productUrl;
                a.notifId = id * 1000 + Math.abs(pid.hashCode() % 997) + 1;
                String price = v != null ? v.optString("price") : "";
                if (avail && v != null) {
                    a.title = (isNew ? "NEW & IN STOCK: " : "BACK IN STOCK: ") + title;
                    a.text = price + " at " + Rules.host(origin) + " (qty " + qty + "). Tap BUY to go straight to checkout.";
                    a.buyUrl = origin + "/cart/" + v.optLong("id") + ":" + qty;
                } else {
                    a.title = "NEW LISTING: " + title;
                    a.text = "Just listed at " + Rules.host(origin) + " but not buyable yet"
                            + (max > 0 ? " at or under " + Rules.money(max) : "") + ". I'll alert again the second it is.";
                    a.buyUrl = productUrl;
                    a.buyLabel = "OPEN";
                    a.autoOpen = false;
                }
                r.alerts.add(a);
            }
            if (prods.length() < 250) break;
        }

        mem.put("baseline", true);
        mem.put("seen", seen);
        Store.saveShopMemory(ctx, id, mem);

        r.status = (baseline ? "Ready. " : "") + matches + " matching listing" + (matches == 1 ? "" : "s")
                + ", " + inStock + " in stock now" + (max > 0 ? " at or under " + Rules.money(max) : "")
                + (overMax > 0 ? " (" + overMax + " in stock but over your max)" : "")
                + ". Alerts for anything new or restocked";
        r.level = Store.LEVEL_WAITING;
        r.buyUrl = origin + "/search?q=" + URLEncoder.encode(firstPhrase(keywords), "UTF-8");
        return r;
    }

    private static String firstPhrase(String keywords) {
        for (String p : keywords.split("[,\\n]")) {
            StringBuilder sb = new StringBuilder();
            for (String word : p.trim().split("\\s+")) {
                if (word.isEmpty() || word.startsWith("-")) continue;
                if (sb.length() > 0) sb.append(' ');
                sb.append(word);
            }
            if (sb.length() > 0) return sb.toString();
        }
        return "";
    }

    /** Any other shop: fetch the page and look for the in-stock / sold-out text. */
    private static Result checkPage(JSONObject w) throws Exception {
        String url = w.getString("url");
        Http h = get(url, false);

        if (Rules.looksLikeQueue(h.finalUrl, h.body)) {
            Result r = new Result();
            r.queue = true;
            r.level = Store.LEVEL_LIVE;
            r.status = "QUEUE IS LIVE. Something is dropping, get in the queue now";
            r.buyUrl = url;
            if (!w.optBoolean("wasQueue", false)) {
                Alert a = new Alert();
                a.title = "QUEUE IS LIVE: " + name(w);
                a.text = Rules.host(url) + " has switched its waiting room on, which usually means a drop. Tap to join the queue.";
                a.buyUrl = url;
                a.openUrl = url;
                a.buyLabel = "JOIN QUEUE";
                a.notifId = w.optInt("id") * 1000 + 999;
                r.alerts.add(a);
            }
            return r;
        }
        if (Rules.looksBlocked(h.code, h.body)) {
            return Result.problem(Rules.host(url) + " is blocking app checks (HTTP " + h.code + "). Retrying slower", true);
        }
        if (h.code >= 400) return Result.problem("Page answered HTTP " + h.code, false);

        String in = w.optString("inText");
        String out = w.optString("outText");
        boolean avail = Rules.pageSaysInStock(h.body, in, out);

        Result r = new Result();
        r.availKnown = true;
        r.available = avail;
        r.buyUrl = url;
        if (avail) {
            r.level = Store.LEVEL_LIVE;
            r.status = "LOOKS IN STOCK" + (out.isEmpty() ? "" : " ('" + out + "' has gone)") + ". Tap OPEN";
        } else {
            r.level = Store.LEVEL_WAITING;
            String b = h.body.toLowerCase(java.util.Locale.ROOT);
            if (!out.isEmpty() && b.contains(out.toLowerCase(java.util.Locale.ROOT))) r.status = "Sold out ('" + out + "' is showing)";
            else r.status = "Not in stock yet ('" + in + "' not showing)";
        }
        if (avail && !w.optBoolean("wasAvailable", false)) {
            Alert a = new Alert();
            a.title = "LOOKS IN STOCK: " + name(w);
            a.text = "The page at " + Rules.host(url) + " has changed to in stock. Tap to open it and check out.";
            a.buyUrl = url;
            a.openUrl = url;
            a.buyLabel = "OPEN TO BUY";
            a.notifId = w.optInt("id") * 1000;
            r.alerts.add(a);
        }
        return r;
    }
}
