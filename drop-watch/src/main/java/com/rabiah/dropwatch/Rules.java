package com.rabiah.dropwatch;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Plain-Java helpers (no Android), so they can be tested on a computer. */
public final class Rules {
    private Rules() {}

    private static final Pattern URL_IN_TEXT = Pattern.compile("https?://[^\\s<>\"']+", Pattern.CASE_INSENSITIVE);
    private static final Pattern PRODUCT_HANDLE = Pattern.compile("/products/([^/?#]+)");
    private static final Pattern VARIANT_PARAM = Pattern.compile("(?:^|[?&])variant=(\\d+)");

    /** Pulls the first web link out of whatever was pasted or shared (Chrome shares "title + link"). */
    public static String extractUrl(String text) {
        if (text == null) return "";
        Matcher m = URL_IN_TEXT.matcher(text.trim());
        if (m.find()) return m.group().replaceAll("[).,;!]+$", "");
        String t = text.trim();
        if (!t.isEmpty() && !t.contains(" ") && t.contains(".")) return "https://" + t;
        return "";
    }

    /** "https://shop.co.uk/collections/x/products/some-box?variant=1" -> "some-box" (or null). */
    public static String productHandle(String path) {
        if (path == null) return null;
        Matcher m = PRODUCT_HANDLE.matcher(path);
        return m.find() ? m.group(1) : null;
    }

    /** The ?variant=123 part of a Shopify link, or 0. */
    public static long variantId(String query) {
        if (query == null) return 0;
        Matcher m = VARIANT_PARAM.matcher(query);
        if (!m.find()) return 0;
        try { return Long.parseLong(m.group(1)); } catch (NumberFormatException e) { return 0; }
    }

    /** Lower case, accents removed (Pokémon -> pokemon), punctuation turned into spaces. */
    public static String normalise(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        n = n.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
        return n;
    }

    /**
     * Keyword rules, e.g. "union arena booster box, prismatic etb, -single".
     * Commas (or new lines) separate alternatives. Within one alternative every word must be in
     * the title. A word starting with "-" must NOT be in the title.
     */
    public static boolean matchesKeywords(String keywords, String title) {
        if (keywords == null || keywords.trim().isEmpty()) return false;
        String t = " " + normalise(title) + " ";
        for (String phrase : keywords.split("[,\\n]")) {
            boolean ok = true, anyWanted = false;
            for (String word : phrase.trim().split("\\s+")) {
                if (word.isEmpty()) continue;
                boolean exclude = word.startsWith("-");
                String core = normalise(exclude ? word.substring(1) : word);
                if (core.isEmpty()) continue;
                boolean found = t.contains(core);
                if (exclude) {
                    if (found) { ok = false; break; }
                } else {
                    anyWanted = true;
                    if (!found) { ok = false; break; }
                }
            }
            if (ok && anyWanted) return true;
        }
        return false;
    }

    /** Signs that a shop's bot protection answered instead of the real page. */
    public static boolean looksBlocked(int code, String body) {
        if (code == 403 || code == 429 || code == 503) return true;
        String b = body == null ? "" : body.toLowerCase(Locale.ROOT);
        String[] strong = {
                "_incapsula_resource", "incapsula incident", "pardon our interruption",
                "px-captcha", "enter the characters you see below", "cf-chl-", "cf_chl_",
                "checking your browser before accessing", "attention required! | cloudflare",
                "request unsuccessful. incapsula", "access to this page has been denied"
        };
        for (String s : strong) if (b.contains(s)) return true;
        if (b.length() < 15000) {
            String[] weak = {"captcha", "access denied", "are you a robot", "unusual traffic"};
            for (String s : weak) if (b.contains(s)) return true;
        }
        return false;
    }

    /** Shop has a virtual queue running (e.g. Pokemon Center on drop day). */
    public static boolean looksLikeQueue(String finalUrl, String body) {
        String u = finalUrl == null ? "" : finalUrl.toLowerCase(Locale.ROOT);
        if (u.contains("queue-it.net") || u.contains("queue-it.com")) return true;
        String b = body == null ? "" : body.toLowerCase(Locale.ROOT);
        return b.contains("you are now in line") || b.contains("your estimated wait time");
    }

    /** Page-text rule: alert when inText is present (if set) and outText is gone (if set). */
    public static boolean pageSaysInStock(String body, String inText, String outText) {
        String b = body == null ? "" : body.toLowerCase(Locale.ROOT);
        String in = inText == null ? "" : inText.trim().toLowerCase(Locale.ROOT);
        String out = outText == null ? "" : outText.trim().toLowerCase(Locale.ROOT);
        if (in.isEmpty() && out.isEmpty()) return false;
        if (!in.isEmpty() && !b.contains(in)) return false;
        if (!out.isEmpty() && b.contains(out)) return false;
        return true;
    }

    /** "49.99" or "£49.99" -> 49.99; anything unreadable -> 0. */
    public static double parsePrice(String s) {
        if (s == null) return 0;
        String t = s.replaceAll("[^0-9.]", "");
        if (t.isEmpty()) return 0;
        try { return Double.parseDouble(t); } catch (NumberFormatException e) { return 0; }
    }

    public static String money(double v) {
        return "£" + String.format(Locale.UK, "%.2f", v);
    }

    /** Shopify .js prices are in pence: 4999 -> "49.99". */
    public static String pence(long minor) {
        return String.format(Locale.UK, "%d.%02d", minor / 100, Math.abs(minor % 100));
    }

    /** Shopify cart links can jump straight into Shop Pay with ?payment=shop_pay. */
    public static String withShopPay(String url) {
        if (url == null || !url.contains("/cart/") || url.contains("payment=")) return url;
        return url + (url.contains("?") ? "&" : "?") + "payment=shop_pay";
    }

    /** "in 2h 5m", "in 40s", "2m ago" for a drop time. */
    public static String until(long ms) {
        boolean past = ms < 0;
        long s = Math.abs(ms) / 1000;
        String t;
        if (s < 60) t = s + "s";
        else if (s < 3600) t = (s / 60) + "m " + (s % 60) + "s";
        else if (s < 86400) t = (s / 3600) + "h " + ((s % 3600) / 60) + "m";
        else t = (s / 86400) + "d " + ((s % 86400) / 3600) + "h";
        return past ? t + " ago" : "in " + t;
    }

    public static String host(String url) {
        try { return new java.net.URL(url).getHost().replaceFirst("^www\\.", ""); }
        catch (Exception e) { return url; }
    }
}
