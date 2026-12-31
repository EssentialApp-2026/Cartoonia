package it.essentialapp.copiamt4;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

/** Mani e occhi su MetaTrader 4. Da solo non fa nulla: esegue i passi decisi da Flow. */
public class Mt4 extends AccessibilityService implements Flow.Scr {
    static final String PKG = "net.metaquotes.metatrader4";
    static volatile Mt4 instance; static volatile boolean busy = false;
    private final Handler ui = new Handler(Looper.getMainLooper()); private BroadcastReceiver unlock; private boolean real;

    @Override protected void onServiceConnected() {
        instance = this; busy = false;
        if (unlock == null) {
            unlock = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { ui.postDelayed(() -> Gate.tryStart(getApplicationContext()), 1200); } };
            registerReceiver(unlock, new IntentFilter(Intent.ACTION_USER_PRESENT));
        }
        ui.postDelayed(() -> Gate.tryStart(getApplicationContext()), 2000);
    }
    @Override public boolean onUnbind(Intent i) { off(); return super.onUnbind(i); }
    @Override public void onDestroy() { off(); super.onDestroy(); }
    private void off() { instance = null; if (unlock != null) { try { unregisterReceiver(unlock); } catch (Exception ignored) { } unlock = null; } }
    @Override public void onInterrupt() { }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }

    void go(Sig g, boolean real) { this.real = real; ui.post(() -> new Flow(this, g, real, Gate.sp(this).getFloat("risk", 1.5f)).start()); }

    // ---------------------------------------------------------------- Flow.Scr
    @Override public N root() {
        AccessibilityNodeInfo r = null;
        try { for (AccessibilityWindowInfo w : getWindows()) { AccessibilityNodeInfo q = w.getRoot(); if (q != null && q.getPackageName() != null && PKG.contentEquals(q.getPackageName())) { r = q; break; } } } catch (Exception ignored) { }
        if (r == null) { r = getRootInActiveWindow(); if (r == null || r.getPackageName() == null || !PKG.contentEquals(r.getPackageName())) return null; }
        return copy(r, null, 0);
    }
    private static N copy(AccessibilityNodeInfo a, N parent, int d) {
        N n = new N(); n.ref = a; n.parent = parent; Rect r = new Rect(); a.getBoundsInScreen(r); n.l = r.left; n.t = r.top; n.r = r.right; n.b = r.bottom;
        n.text = a.getText() == null || a.isShowingHintText() ? "" : a.getText().toString(); n.desc = a.getContentDescription() == null ? "" : a.getContentDescription().toString();
        n.id = a.getViewIdResourceName() == null ? "" : a.getViewIdResourceName(); n.cls = String.valueOf(a.getClassName()); n.click = a.isClickable(); n.edit = a.isEditable(); n.scroll = a.isScrollable();
        if (d < 40) for (int i = 0; i < a.getChildCount(); i++) { AccessibilityNodeInfo k = a.getChild(i); if (k != null) n.kids.add(copy(k, n, d + 1)); }
        return n;
    }
    @Override public boolean open() {
        Intent i = getPackageManager().getLaunchIntentForPackage(PKG); if (i == null) return false;
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)); return true; } catch (Exception e) { return false; }
    }
    @Override public void back() { performGlobalAction(GLOBAL_ACTION_BACK); }
    @Override public void tap(N n) {
        N c = n; for (int i = 0; i < 4 && c != null && !c.click; i++) c = c.parent;
        if (c == null || !c.click || !((AccessibilityNodeInfo) c.ref).performAction(AccessibilityNodeInfo.ACTION_CLICK)) touch(n, 60);
    }
    @Override public void hold(N n) { touch(n, 900); }
    private void touch(N n, long ms) {
        if (n.r <= n.l || n.b <= n.t) return; Path p = new Path(); p.moveTo(n.cx(), n.cy());
        dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }
    @Override public void set(N n, String v) {
        AccessibilityNodeInfo a = (AccessibilityNodeInfo) n.ref; Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, v);
        if (!a.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) { a.performAction(AccessibilityNodeInfo.ACTION_FOCUS); a.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); }
    }
    @Override public void later(Runnable r, long ms) { ui.postDelayed(r, ms); }
    @Override public long now() { return System.currentTimeMillis(); }
    @Override public boolean stillReal() { return Gate.sp(this).getInt("mode", Gate.OFF) == Gate.REAL; }
    @Override public double peak(double b) { double p = Math.max(Gate.sp(this).getFloat("peak", 0), b); Gate.sp(this).edit().putFloat("peak", (float) p).apply(); return p; }
    @Override public void stopAll() { Gate.sp(this).edit().putInt("mode", Gate.OFF).apply(); }
    @Override public void end(boolean ok, boolean sent, String msg, String log) {
        StringBuilder d = new StringBuilder(); try { N r = root(); if (r != null) dump(r, d, 0); } catch (Throwable ignored) { }
        String s = d.length() > 60000 ? d.substring(0, 60000) : d.toString();
        android.content.SharedPreferences.Editor e = Gate.sp(this).edit().putString("tech", log + "\n" + s.replaceAll("(?<![0-9.,])[0-9]{6,}(?![0-9.,])", "######"));
        if (ok && !real) e.putBoolean("tested", true); e.apply(); busy = false;
        Gate.say(this, 2, (ok ? "✅ " : "⚠ ") + (real ? "Ordine su MT4" : "Prova su MT4"), msg);
    }
    private static void dump(N n, StringBuilder s, int d) {
        for (int i = 0; i < d; i++) s.append(' ');
        s.append(n.cls).append(" [").append(n.l).append(',').append(n.t).append(',').append(n.r).append(',').append(n.b).append(']').append(n.edit ? " EDIT" : "").append(n.click ? " CLICK" : "").append(" \"").append(n.label()).append("\" ").append(n.id).append('\n');
        for (N k : n.kids) dump(k, s, d + 1);
    }
}
