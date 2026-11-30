package com.rabiah.watexter;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Sends a WhatsApp message one word at a time by driving the WhatsApp app:
 * types each word into the compose box and taps Send, for the chat that is open.
 */
public class WaSender extends AccessibilityService {
    public static volatile WaSender instance;
    public static volatile String lastStatus = "";

    private final Handler handler = new Handler(Looper.getMainLooper());

    private String[] words;
    private int index;
    private long gapMs;
    private boolean running;
    private long deadline;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { /* polling is used instead */ }

    @Override
    public void onInterrupt() { stopJob("Interrupted"); }

    public boolean isBusy() { return running; }

    public void startJob(String[] words, long gapMs) {
        this.words = words;
        this.index = 0;
        this.gapMs = Math.max(400, gapMs);
        this.running = true;
        this.deadline = System.currentTimeMillis() + 25_000;
        setStatus("Starting…");
        handler.postDelayed(this::step, 1500);
    }

    public void stopJob(String why) {
        running = false;
        handler.removeCallbacksAndMessages(null);
        setStatus(why);
    }

    private void step() {
        if (!running) return;
        if (index >= words.length) {
            running = false;
            toast("WA Texter: done, sent " + words.length + " words");
            setStatus("Done — sent " + words.length + " words");
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || !isWhatsApp(root)) {
            if (waitOrGiveUp("Open WhatsApp to the conversation")) handler.postDelayed(this::step, 500);
            return;
        }

        AccessibilityNodeInfo field = findCompose(root);
        if (field == null) {
            if (waitOrGiveUp("Couldn't find the message box")) handler.postDelayed(this::step, 500);
            return;
        }

        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, words[index]);
        field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);

        deadline = System.currentTimeMillis() + 25_000;
        handler.postDelayed(this::pressSend, 350);
    }

    private void pressSend() {
        if (!running) return;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && isWhatsApp(root)) {
            AccessibilityNodeInfo send = findSend(root);
            if (send != null) {
                AccessibilityNodeInfo target = send;
                while (target != null && !target.isClickable()) target = target.getParent();
                if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    index++;
                    setStatus("Sent " + index + " of " + words.length);
                    deadline = System.currentTimeMillis() + 25_000;
                    handler.postDelayed(this::step, gapMs);
                    return;
                }
            }
        }
        if (System.currentTimeMillis() > deadline) {
            stopJob("Stopped — couldn't find the Send button for word " + (index + 1));
            toast("WA Texter stopped: couldn't find Send");
            return;
        }
        handler.postDelayed(this::pressSend, 400);
    }

    private boolean waitOrGiveUp(String why) {
        if (System.currentTimeMillis() > deadline) {
            stopJob("Stopped — " + why);
            toast("WA Texter stopped: " + why);
            return false;
        }
        return true;
    }

    private boolean isWhatsApp(AccessibilityNodeInfo root) {
        CharSequence pkg = root.getPackageName();
        if (pkg == null) return false;
        String p = pkg.toString();
        return p.equals("com.whatsapp") || p.equals("com.whatsapp.w4b");
    }

    // ---- node finding ------------------------------------------------------

    private static AccessibilityNodeInfo findCompose(AccessibilityNodeInfo root) {
        for (String id : new String[]{"com.whatsapp:id/entry", "com.whatsapp.w4b:id/entry"}) {
            List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByViewId(id);
            if (found != null) for (AccessibilityNodeInfo n : found) if (n.isVisibleToUser()) return n;
        }
        // Fallback: the last editable field on screen is the compose box.
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        collectEditable(root, out, 0);
        return out.isEmpty() ? null : out.get(out.size() - 1);
    }

    private static void collectEditable(AccessibilityNodeInfo node, List<AccessibilityNodeInfo> out, int depth) {
        if (node == null || depth > 60) return;
        if (node.isEditable() && node.isVisibleToUser()) out.add(node);
        for (int i = 0; i < node.getChildCount(); i++) collectEditable(node.getChild(i), out, depth + 1);
    }

    private static AccessibilityNodeInfo findSend(AccessibilityNodeInfo root) {
        for (String id : new String[]{"com.whatsapp:id/send", "com.whatsapp.w4b:id/send"}) {
            List<AccessibilityNodeInfo> found = root.findAccessibilityNodeInfosByViewId(id);
            if (found != null) for (AccessibilityNodeInfo n : found) if (n.isVisibleToUser()) return n;
        }
        return searchDesc(root, 0);
    }

    private static AccessibilityNodeInfo searchDesc(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 60) return null;
        CharSequence cd = node.getContentDescription();
        if (cd != null && node.isVisibleToUser() && cd.toString().toLowerCase().startsWith("send")) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo found = searchDesc(node.getChild(i), depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    // ---- helpers -----------------------------------------------------------

    private void setStatus(String s) { lastStatus = s; }

    private void toast(String s) {
        handler.post(() -> Toast.makeText(getApplicationContext(), s, Toast.LENGTH_SHORT).show());
    }
}
