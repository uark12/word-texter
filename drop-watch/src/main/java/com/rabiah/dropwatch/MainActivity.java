package com.rabiah.dropwatch;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    private static final String NOTIF_PERMISSION = "android.permission.POST_NOTIFICATIONS";

    private LinearLayout content;
    private Button tabWatch, tabAdd, tabLog;
    private int currentTab = 0;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<Integer, TextView[]> statusViews = new HashMap<>();
    private String listSignature = "";
    private String sharedLink = "";
    private long addDropAt = 0;

    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            refreshStatuses();
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Alerts.ensureChannels(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabWatch = tabButton("Watching", 0);
        tabAdd = tabButton("Add", 1);
        tabLog = tabButton("Log", 2);
        tabs.addView(tabWatch, weight());
        tabs.addView(tabAdd, weight());
        tabs.addView(tabLog, weight());
        root.addView(tabs);

        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        content.setPadding(pad, dp(8), pad, pad);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(NOTIF_PERMISSION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{NOTIF_PERMISSION}, 1);
        }
        if (Store.running(this) && !WatchService.alive) WatchService.start(this);

        boolean shared = handleShare(getIntent());
        showTab(shared ? 1 : 0);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleShare(intent)) showTab(1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentTab != 1) showTab(currentTab);
        ui.removeCallbacks(refresher);
        ui.post(refresher);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(refresher);
    }

    /** A link shared from Chrome ("Share" -> Drop Watch) lands on the Add tab, pre-filled. */
    private boolean handleShare(Intent i) {
        if (i == null || !Intent.ACTION_SEND.equals(i.getAction())) return false;
        String link = Rules.extractUrl(i.getStringExtra(Intent.EXTRA_TEXT));
        if (link.isEmpty()) return false;
        sharedLink = link;
        return true;
    }

    // ------------------------------------------------------------------ tabs

    private Button tabButton(String text, int index) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> showTab(index));
        return b;
    }

    private void showTab(int index) {
        currentTab = index;
        tabWatch.setTypeface(null, index == 0 ? Typeface.BOLD : Typeface.NORMAL);
        tabAdd.setTypeface(null, index == 1 ? Typeface.BOLD : Typeface.NORMAL);
        tabLog.setTypeface(null, index == 2 ? Typeface.BOLD : Typeface.NORMAL);
        content.removeAllViews();
        statusViews.clear();
        if (index == 0) buildWatchTab();
        else if (index == 1) buildAddTab();
        else buildLogTab();
    }

    // ------------------------------------------------------------------ watching tab

    private void buildWatchTab() {
        Switch on = new Switch(this);
        on.setTextSize(20);
        on.setTypeface(null, Typeface.BOLD);
        on.setChecked(Store.running(this));
        on.setText(on.isChecked() ? "Watching is ON" : "Watching is OFF");
        on.setPadding(0, dp(8), 0, dp(8));
        on.setOnCheckedChangeListener((b, checked) -> {
            Store.setRunning(this, checked);
            if (checked) WatchService.start(this);
            else WatchService.stop(this);
            on.setText(checked ? "Watching is ON" : "Watching is OFF");
        });
        content.addView(on);

        if (!notificationsAllowed()) {
            content.addView(status("⚠️ Notifications are off, so you won't hear drop alerts.", false));
            content.addView(button("Turn on notifications", v -> fixNotifications()));
        }
        if (!batteryUnrestricted()) {
            content.addView(status("⚠️ Android may pause checks when the screen is off. Allow Drop Watch to run in the background.", false));
            content.addView(button("Allow background running", v -> fixBattery()));
        }

        buildSpeedSettings();

        List<JSONObject> ws = Store.watches(this);
        listSignature = signature(ws);
        if (ws.isEmpty()) {
            content.addView(note("Nothing watched yet. Tap Add, or open a product in Chrome and use Share → Drop Watch."));
        }
        for (JSONObject w : ws) content.addView(card(w));

        content.addView(note("\nBefore a drop: sign in to each shop in Chrome and set up Google Pay or Shop Pay there. "
                + "Then BUY on an alert lands you on checkout and it's one more tap to pay."));
    }

    private void buildSpeedSettings() {
        content.addView(label("Speed"));
        CheckBox auto = check("Open checkout by itself the moment something drops", Store.autoOpen(this));
        auto.setOnCheckedChangeListener((b, on) -> { Store.setFlag(this, "auto_open", on); showTab(0); });
        content.addView(auto);
        if (Store.autoOpen(this) && !Alerts.canOpenFromBackground(this)) {
            content.addView(status("To open checkout even while you're using another app, allow \"Display over other apps\". "
                    + "Without it, checkout opens when you unlock the phone or tap the alert.", false));
            content.addView(button("Allow display over other apps", v -> {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
                } catch (Exception e) { toast("Find Drop Watch in Settings > Apps > Special access > Display over other apps"); }
            }));
            if (!Alerts.canUseFullScreen(this)) {
                content.addView(status("Also allow full-screen alerts, so a drop can wake the screen.", false));
                content.addView(button("Allow full-screen alerts", v -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) { toast("Find Drop Watch in Settings > Apps > Special access > Full-screen notifications"); }
                }));
            }
        }
        CheckBox pay = check("Go straight to Shop Pay on Shopify shops (one-tap pay)", Store.shopPay(this));
        pay.setOnCheckedChangeListener((b, on) -> Store.setFlag(this, "shop_pay", on));
        content.addView(pay);
        if (Alerts.hasChrome(this)) {
            CheckBox chrome = check("Open links in Chrome (where you're signed in)", Store.useChrome(this));
            chrome.setOnCheckedChangeListener((b, on) -> Store.setFlag(this, "use_chrome", on));
            content.addView(chrome);
        }
    }

    private View card(JSONObject w) {
        int id = w.optInt("id");
        String type = w.optString("type");
        boolean paused = w.optBoolean("paused");

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(12);
        card.setPadding(p, p, p, dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFF2F2F2);
        bg.setCornerRadius(dp(10));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        card.setLayoutParams(lp);

        TextView title = new TextView(this);
        title.setText(Runner.label(w));
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.BLACK);
        card.addView(title);

        String kind = Store.TYPE_PRODUCT.equals(type) ? "One-tap product"
                : Store.TYPE_SHOP.equals(type) ? "Whole shop: " + w.optString("keywords")
                : "Page watch";
        int qty = w.optInt("qty", 1);
        double max = w.optDouble("maxPrice", 0);
        long dropAt = w.optLong("dropAt", 0);
        TextView sub = small(Rules.host(w.optString("url")) + " · " + kind + " · every " + w.optInt("interval", 10) + "s"
                + (qty > 1 ? " · qty " + qty : "") + (max > 0 ? " · max " + Rules.money(max) : "")
                + (dropAt > 0 ? " · drop " + new SimpleDateFormat("EEE d MMM HH:mm", Locale.UK).format(new Date(dropAt)) : "")
                + (paused ? " · PAUSED" : ""));
        card.addView(sub);

        TextView st = new TextView(this);
        st.setTextSize(15);
        st.setPadding(0, dp(6), 0, 0);
        card.addView(st);
        TextView checked = small("");
        card.addView(checked);
        statusViews.put(id, new TextView[]{st, checked});
        fillStatus(w, st, checked);

        LinearLayout row1 = row();
        row1.addView(smallButton("Open", v -> openWatch(id)), weight());
        row1.addView(smallButton("Test alert", v -> testAlert(id)), weight());
        row1.addView(smallButton("Check now", v -> checkNow(id)), weight());
        card.addView(row1);

        LinearLayout row2 = row();
        row2.addView(smallButton(paused ? "Resume" : "Pause", v -> togglePause(id)), weight());
        row2.addView(smallButton("Speed", v -> editSpeed(id)), weight());
        row2.addView(smallButton("Delete", v -> confirmDelete(id)), weight());
        card.addView(row2);
        return card;
    }

    private void fillStatus(JSONObject w, TextView st, TextView checked) {
        long now = System.currentTimeMillis();
        if (w.optBoolean("paused")) {
            st.setText("Paused");
            st.setTextColor(0xFF777777);
        } else if (Runner.isBusy(w.optInt("id")) && w.optLong("lastChecked") == 0) {
            st.setText("Checking…");
            st.setTextColor(0xFF444444);
        } else {
            st.setText(w.optString("status", "Not checked yet. Switch watching ON or tap Check now"));
            int level = w.optInt("level", Store.LEVEL_WAITING);
            st.setTextColor(level == Store.LEVEL_LIVE ? 0xFF1B7F2A : level == Store.LEVEL_PROBLEM ? 0xFFC62828 : 0xFF333333);
            st.setTypeface(null, level == Store.LEVEL_LIVE ? Typeface.BOLD : Typeface.NORMAL);
        }
        long last = w.optLong("lastChecked", 0);
        String t = last == 0 ? "" : "Last checked " + ago(now - last);
        long back = w.optLong("backoffUntil", 0);
        if (back > now) t += " · next try in " + ago(back - now).replace(" ago", "");
        long dropAt = w.optLong("dropAt", 0);
        if (dropAt > 0 && now < dropAt + Store.BURST_AFTER_MS) {
            boolean burst = now >= dropAt - Store.BURST_BEFORE_MS;
            t += (t.isEmpty() ? "" : " · ") + "Drop " + Rules.until(dropAt - now) + (burst ? " · FAST CHECKS ON" : "");
        }
        checked.setText(t);
    }

    private void refreshStatuses() {
        if (currentTab != 0) return;
        List<JSONObject> ws = Store.watches(this);
        if (!signature(ws).equals(listSignature)) { showTab(0); return; }
        for (JSONObject w : ws) {
            TextView[] v = statusViews.get(w.optInt("id"));
            if (v != null) fillStatus(w, v[0], v[1]);
        }
    }

    private static String signature(List<JSONObject> ws) {
        StringBuilder sb = new StringBuilder();
        for (JSONObject w : ws) {
            sb.append(w.optInt("id")).append(w.optBoolean("paused")).append(w.optInt("interval"))
                    .append(w.optString("name")).append('|');
        }
        return sb.toString();
    }

    private static String ago(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s < 60) return s + "s ago";
        if (s < 3600) return (s / 60) + "m ago";
        return (s / 3600) + "h ago";
    }

    // ------------------------------------------------------------------ watch actions

    private void openWatch(int id) {
        JSONObject w = Store.find(this, id);
        if (w == null) return;
        String url = Store.TYPE_SHOP.equals(w.optString("type"))
                ? w.optString("buyUrl", w.optString("url"))
                : w.optString("url");
        try { startActivity(Alerts.view(this, url)); }
        catch (Exception e) { toast("No browser found to open " + url); }
    }

    private void testAlert(int id) {
        JSONObject w = Store.find(this, id);
        if (w == null) return;
        if (!notificationsAllowed()) { toast("Turn notifications on first"); fixNotifications(); return; }
        Alerts.test(this, w);
        toast(Store.autoOpen(this)
                ? "Test alert sent. Checkout should open by itself (or when you unlock)."
                : "Test alert sent. Pull down your notifications and try the button.");
    }

    private void checkNow(int id) {
        TextView[] v = statusViews.get(id);
        if (v != null) { v[0].setText("Checking…"); v[0].setTextColor(0xFF444444); }
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            boolean ran = Runner.run(app, id, true);
            ui.post(() -> {
                if (!ran) toast("Already checking that one");
                refreshStatuses();
            });
        }).start();
    }

    private void togglePause(int id) {
        Store.update(this, id, w -> {
            boolean p = !w.optBoolean("paused");
            w.put("paused", p);
            if (!p) w.put("backoffUntil", 0);
        });
        showTab(0);
    }

    private void editSpeed(int id) {
        JSONObject w = Store.find(this, id);
        if (w == null) return;
        int min = Store.TYPE_PAGE.equals(w.optString("type")) ? 30 : 5;
        EditText e = edit(String.valueOf(w.optInt("interval", 10)), "seconds");
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        new AlertDialog.Builder(this)
                .setTitle("Check every how many seconds?")
                .setMessage("Fastest allowed here is " + min + "s. Any faster and shops start blocking you, usually right when the drop happens.")
                .setView(e)
                .setPositiveButton("Save", (d, which) -> {
                    int s = parseInt(e.getText().toString(), 10);
                    int val = Math.max(min, Math.min(3600, s));
                    Store.update(this, id, x -> x.put("interval", val));
                    if (s < min) toast("Set to the fastest allowed: " + min + "s");
                    showTab(0);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDelete(int id) {
        JSONObject w = Store.find(this, id);
        if (w == null) return;
        new AlertDialog.Builder(this)
                .setTitle("Stop watching?")
                .setMessage(Runner.label(w))
                .setPositiveButton("Delete", (d, which) -> {
                    Store.remove(this, id);
                    Store.log(this, "🗑️ Removed " + Runner.label(w));
                    showTab(0);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ------------------------------------------------------------------ add tab

    private void buildAddTab() {
        content.addView(note("Paste a product link to watch that product, or a shop's homepage plus keywords "
                + "to catch any new listing. Tip: in Chrome, Share → Drop Watch fills this in for you."));

        content.addView(label("Link"));
        EditText link = edit(sharedLink, "https://…");
        link.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        content.addView(link);

        content.addView(label("Name (optional)"));
        EditText name = edit("", "e.g. Prismatic ETB");
        content.addView(name);

        content.addView(label("Keywords, for watching a whole shop (optional)"));
        EditText kw = edit("", "union arena booster box, prismatic etb, -single");
        kw.setMinLines(2);
        kw.setGravity(Gravity.TOP | Gravity.START);
        content.addView(kw);
        content.addView(small("Commas separate options. All words in an option must be in the title. Start a word with - to exclude it."));

        LinearLayout nums = row();
        LinearLayout qBox = new LinearLayout(this);
        qBox.setOrientation(LinearLayout.VERTICAL);
        qBox.addView(label("Quantity"));
        EditText qty = edit("1", "1");
        qty.setInputType(InputType.TYPE_CLASS_NUMBER);
        qBox.addView(qty);
        LinearLayout iBox = new LinearLayout(this);
        iBox.setOrientation(LinearLayout.VERTICAL);
        iBox.addView(label("Check every (seconds)"));
        EditText every = edit("10", "10");
        every.setInputType(InputType.TYPE_CLASS_NUMBER);
        iBox.addView(every);
        nums.addView(qBox, weight());
        nums.addView(iBox, weight());
        content.addView(nums);

        content.addView(label("Max price each, £ (optional)"));
        EditText maxP = edit("", "e.g. 54.99 for RRP. Alerts only at or under this");
        maxP.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        content.addView(maxP);
        content.addView(small("Works on one-tap (Shopify) shops. Stops alerts for scalper-priced listings."));

        content.addView(label("Drop time (optional, if the shop has announced one)"));
        TextView dropLabel = small(addDropAt == 0 ? "Not set" : fmtDrop(addDropAt));
        content.addView(dropLabel);
        LinearLayout dropRow = row();
        dropRow.addView(smallButton("Set drop time", v -> pickDropTime(dropLabel)), weight());
        dropRow.addView(smallButton("Clear", v -> { addDropAt = 0; dropLabel.setText("Not set"); }), weight());
        content.addView(dropRow);
        content.addView(small("1-minute warning, checks every 2 seconds from 30s before to 15 minutes after, "
                + "and pages without one-tap checkout open by themselves at the time."));

        TextView pageHead = label("Only used for shops without one-tap checkout (Pokémon Center, Smyths, Argos, Amazon…)");
        pageHead.setPadding(0, dp(18), 0, 0);
        content.addView(pageHead);
        content.addView(label("Alert when the page NO LONGER shows"));
        EditText out = edit("Out of stock", "e.g. Out of stock / Sold out / Coming soon");
        content.addView(out);
        content.addView(label("…and (optional) the page DOES show"));
        EditText in = edit("", "e.g. Add to basket");
        content.addView(in);

        TextView progress = small("");
        Button add = button("Add watch", null);
        add.setOnClickListener(v -> {
            String l = link.getText().toString().trim();
            String k = kw.getText().toString().trim();
            if (Rules.extractUrl(l).isEmpty()) { toast("Paste a link first"); return; }
            add.setEnabled(false);
            progress.setText("Checking the link…");
            String nm = name.getText().toString().trim();
            int q = Math.max(1, Math.min(20, parseInt(qty.getText().toString(), 1)));
            int sec = parseInt(every.getText().toString(), 10);
            String outT = out.getText().toString().trim();
            String inT = in.getText().toString().trim();
            double maxPrice = Rules.parsePrice(maxP.getText().toString());
            long dropAt = addDropAt;
            android.content.Context app = getApplicationContext();
            new Thread(() -> {
                String msg;
                Integer newId = null;
                try {
                    JSONObject w = Checker.detect(l, k);
                    String type = w.getString("type");
                    if (Store.TYPE_PAGE.equals(type) && outT.isEmpty() && inT.isEmpty()) {
                        throw new Exception("This shop doesn't allow one-tap checking, so I need to know what the page says "
                                + "when it's sold out (e.g. 'Out of stock').");
                    }
                    int min = Store.TYPE_PAGE.equals(type) ? 30 : 5;
                    int id = Store.nextId(app);
                    w.put("id", id);
                    if (!nm.isEmpty()) w.put("name", nm);
                    w.put("qty", q);
                    if (maxPrice > 0) w.put("maxPrice", maxPrice);
                    if (dropAt > System.currentTimeMillis() - Store.BURST_AFTER_MS) w.put("dropAt", dropAt);
                    w.put("interval", Math.max(min, Math.min(3600, sec)));
                    if (Store.TYPE_PAGE.equals(type)) {
                        w.put("outText", outT);
                        w.put("inText", inT);
                    }
                    Store.put(app, w);
                    Store.log(app, "➕ Added " + Runner.label(w) + " (" + type + ")");
                    newId = id;
                    if (Store.TYPE_PRODUCT.equals(type)) {
                        msg = "One-tap watch added. BUY on the alert goes straight to checkout.";
                    } else if (Store.TYPE_SHOP.equals(type)) {
                        msg = "Shop watch added. The first check learns what's already listed; then you're alerted for anything new or restocked.";
                    } else {
                        msg = "Page watch added (checks every " + w.getInt("interval") + "s). This shop has no one-tap checkout, "
                                + "so the alert opens the page. If the status says it's blocking checks, that shop can't be watched from a phone app.";
                    }
                } catch (Exception e) {
                    msg = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                final String m = msg;
                final Integer added = newId;
                ui.post(() -> {
                    add.setEnabled(true);
                    progress.setText(added == null ? m : "");
                    if (added != null) {
                        new AlertDialog.Builder(this).setMessage(m).setPositiveButton("OK", null).show();
                        sharedLink = "";
                        addDropAt = 0;
                        showTab(0);
                        new Thread(() -> Runner.run(app, added, false)).start();
                    }
                });
            }).start();
        });
        content.addView(add);
        content.addView(progress);
    }

    private void pickDropTime(TextView label) {
        Calendar cal = Calendar.getInstance();
        if (addDropAt > 0) cal.setTimeInMillis(addDropAt);
        new DatePickerDialog(this, (dp, y, m, d) -> {
            new TimePickerDialog(this, (tp, h, min) -> {
                Calendar c = Calendar.getInstance();
                c.set(y, m, d, h, min, 0);
                c.set(Calendar.MILLISECOND, 0);
                addDropAt = c.getTimeInMillis();
                label.setText(fmtDrop(addDropAt));
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show();
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show();
    }

    private static String fmtDrop(long t) {
        return new SimpleDateFormat("EEE d MMM yyyy, HH:mm", Locale.UK).format(new Date(t))
                + " (" + Rules.until(t - System.currentTimeMillis()) + ")";
    }

    // ------------------------------------------------------------------ log tab

    private void buildLogTab() {
        LinearLayout r = row();
        r.addView(smallButton("Refresh", v -> showTab(2)), weight());
        r.addView(smallButton("Clear log", v -> { Store.clearLog(this); showTab(2); }), weight());
        content.addView(r);
        TextView t = new TextView(this);
        String log = Store.logText(this);
        t.setText(log.isEmpty() ? "Nothing yet." : log);
        t.setTextSize(13);
        t.setTextIsSelectable(true);
        t.setPadding(0, dp(8), 0, 0);
        content.addView(t);
    }

    // ------------------------------------------------------------------ permissions

    private boolean notificationsAllowed() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        return nm == null || nm.areNotificationsEnabled();
    }

    private void fixNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !Store.prefs(this).getBoolean("asked_notif", false)) {
            Store.prefs(this).edit().putBoolean("asked_notif", true).apply();
            requestPermissions(new String[]{NOTIF_PERMISSION}, 1);
            return;
        }
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        startActivity(i);
    }

    private boolean batteryUnrestricted() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void fixBattery() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (currentTab == 0) showTab(0);
    }

    // ------------------------------------------------------------------ view helpers

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private static LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(0xFF222222);
        t.setPadding(0, dp(12), 0, dp(2));
        return t;
    }

    private TextView note(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setTextColor(0xFF444444);
        t.setPadding(0, dp(8), 0, dp(4));
        return t;
    }

    private TextView small(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(0xFF777777);
        return t;
    }

    private TextView status(String s, boolean good) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setTextColor(good ? 0xFF1B7F2A : 0xFFB26A00);
        t.setPadding(0, dp(8), 0, dp(4));
        return t;
    }

    private CheckBox check(String text, boolean on) {
        CheckBox c = new CheckBox(this);
        c.setText(text);
        c.setChecked(on);
        c.setTextSize(15);
        return c;
    }

    private EditText edit(String value, String hint) {
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(hint);
        e.setSingleLine(false);
        return e;
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    private Button smallButton(String text, View.OnClickListener l) {
        Button b = button(text, l);
        b.setTextSize(13);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(4), dp(6), dp(4), dp(6));
        return b;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private static int parseInt(String s, int fallback) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return fallback; }
    }
}
