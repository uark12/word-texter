package com.rabiah.watexter;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQ_CONTACT = 2;

    private EditText phoneInput, messageInput;
    private TextView contactLabel, speedLabel, statusLabel, a11yStatus;
    private SeekBar speedBar;
    private RadioGroup appGroup;
    private Button sendBtn, stopBtn, a11yBtn;

    private final Handler handler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        int pad = dp(16);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        a11yStatus = new TextView(this);
        a11yStatus.setPadding(dp(10), dp(10), dp(10), dp(10));
        root.addView(a11yStatus);
        a11yBtn = new Button(this);
        a11yBtn.setText("Turn on Accessibility");
        a11yBtn.setAllCaps(false);
        a11yBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        root.addView(a11yBtn);

        root.addView(label("Send to"));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        phoneInput = new EditText(this);
        phoneInput.setHint("Phone number (with country code)");
        phoneInput.setInputType(InputType.TYPE_CLASS_PHONE);
        row.addView(phoneInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button pick = new Button(this);
        pick.setText("Contacts");
        pick.setAllCaps(false);
        pick.setOnClickListener(v -> pickContact());
        row.addView(pick);
        root.addView(row);
        contactLabel = new TextView(this);
        root.addView(contactLabel);

        appGroup = new RadioGroup(this);
        appGroup.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton wa = new RadioButton(this); wa.setText("WhatsApp"); wa.setId(1); wa.setChecked(true);
        RadioButton biz = new RadioButton(this); biz.setText("WhatsApp Business"); biz.setId(2);
        appGroup.addView(wa);
        appGroup.addView(biz);
        root.addView(appGroup);

        root.addView(label("Message (each word is sent as its own WhatsApp text)"));
        messageInput = new EditText(this);
        messageInput.setHint("Type or paste your story here…");
        messageInput.setMinLines(6);
        messageInput.setGravity(Gravity.TOP | Gravity.START);
        messageInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        root.addView(messageInput);

        speedLabel = label("");
        root.addView(speedLabel);
        speedBar = new SeekBar(this);
        speedBar.setMax(50); // 0..50 -> 0.0s..5.0s on top of the typing time
        speedBar.setProgress(8);
        speedBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { updateSpeedLabel(); }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        root.addView(speedBar);
        updateSpeedLabel();

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        sendBtn = new Button(this);
        sendBtn.setText("Send");
        sendBtn.setAllCaps(false);
        sendBtn.setOnClickListener(v -> start());
        stopBtn = new Button(this);
        stopBtn.setText("Stop");
        stopBtn.setAllCaps(false);
        stopBtn.setOnClickListener(v -> {
            if (WaSender.instance != null) WaSender.instance.stopJob("Stopped");
            statusLabel.setText("Stopped.");
        });
        buttons.addView(sendBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        buttons.addView(stopBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(buttons);

        statusLabel = new TextView(this);
        statusLabel.setPadding(0, dp(8), 0, 0);
        root.addView(statusLabel);

        root.addView(note("How it works: when you tap Send, WhatsApp opens to the chat and this app types each word "
                + "and presses Send for you. Keep the phone unlocked and leave WhatsApp on screen while it runs — if "
                + "you switch away, it pauses."));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshA11y();
        if (WaSender.instance != null && !WaSender.lastStatus.isEmpty()) {
            statusLabel.setText(WaSender.lastStatus);
        }
    }

    private void refreshA11y() {
        boolean on = accessibilityOn();
        a11yStatus.setText(on
                ? "✅ Accessibility is on — ready to send"
                : "⚠️ Accessibility is off. WA Texter can't type and press Send until you turn it on below "
                + "(Settings → Accessibility → Installed apps → WA Texter).");
        a11yStatus.setBackgroundColor(on ? Color.rgb(220, 245, 225) : Color.rgb(255, 236, 210));
        a11yBtn.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    private boolean accessibilityOn() {
        if (WaSender.instance != null) return true;
        String flat = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return flat != null && flat.contains(getPackageName());
    }

    private void start() {
        String target = normalisePhone(phoneInput.getText().toString());
        if (target.length() < 7) { toast("Enter a phone number with country code"); return; }
        String text = messageInput.getText().toString().trim();
        if (text.isEmpty()) { toast("Type a message first"); return; }
        if (!accessibilityOn() || WaSender.instance == null) {
            toast("Turn on Accessibility for WA Texter first");
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return;
        }
        if (WaSender.instance.isBusy()) { toast("Already sending — tap Stop first"); return; }

        final String[] words = text.split("\\s+");
        final long gap = Math.max(400, speedBar.getProgress() * 100L);
        String pkg = appGroup.getCheckedRadioButtonId() == 2 ? "com.whatsapp.w4b" : "com.whatsapp";

        // Open WhatsApp directly to this chat.
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=" + target));
        open.setPackage(pkg);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(open);
        } catch (Exception e) {
            toast("Couldn't open WhatsApp — is it installed?");
            return;
        }
        statusLabel.setText("Opening WhatsApp…");
        handler.postDelayed(() -> {
            if (WaSender.instance != null) WaSender.instance.startJob(words, gap);
        }, 1500);
        toast("Sending " + words.length + " words — watch WhatsApp");
    }

    private static String normalisePhone(String raw) {
        String d = raw.replaceAll("[^0-9]", "");
        if (d.startsWith("00")) d = d.substring(2);
        else if (d.startsWith("0")) d = "44" + d.substring(1);
        return d;
    }

    private void pickContact() {
        Intent i = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
        try { startActivityForResult(i, REQ_CONTACT); }
        catch (Exception e) { toast("No contacts app found"); }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CONTACT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        String[] cols = {ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME};
        try (Cursor c = getContentResolver().query(data.getData(), cols, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                phoneInput.setText(c.getString(0));
                contactLabel.setText("Contact: " + c.getString(1));
            }
        } catch (Exception e) {
            toast("Couldn't read that contact");
        }
    }

    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setPadding(0, dp(14), 0, dp(4));
        t.setTextSize(16);
        return t;
    }

    private TextView note(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(Color.GRAY);
        t.setPadding(0, dp(16), 0, 0);
        return t;
    }

    private long gapMs() { return speedBar.getProgress() * 100L; }

    private void updateSpeedLabel() {
        speedLabel.setText(String.format("Gap between words: %.1f seconds", gapMs() / 1000.0));
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
}
