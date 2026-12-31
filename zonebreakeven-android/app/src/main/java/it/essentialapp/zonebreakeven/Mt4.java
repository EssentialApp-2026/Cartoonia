package it.essentialapp.zonebreakeven;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

/** Assistente per MetaTrader 4 sul telefono. Da solo non fa nulla: lavora solo quando Auto lo chiama. */
public class Mt4 extends AccessibilityService {
    static final String PKG = "net.metaquotes.metatrader4";
    static volatile Mt4 instance;
    private BroadcastReceiver unlock;

    @Override protected void onServiceConnected() {
        instance = this;
        if (unlock == null) {
            unlock = new BroadcastReceiver() { @Override public void onReceive(Context c, Intent i) { new Handler(Looper.getMainLooper()).postDelayed(() -> Auto.tryStart(getApplicationContext()), 1500); } };
            registerReceiver(unlock, new IntentFilter(Intent.ACTION_USER_PRESENT));
        }
    }
    @Override public boolean onUnbind(Intent i) { off(); return super.onUnbind(i); }
    @Override public void onDestroy() { off(); super.onDestroy(); }
    private void off() { instance = null; if (unlock != null) { try { unregisterReceiver(unlock); } catch (Exception ignored) { } unlock = null; } }
    @Override public void onInterrupt() { }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }

    AccessibilityNodeInfo root() {
        try {
            for (AccessibilityWindowInfo w : getWindows()) { AccessibilityNodeInfo r = w.getRoot(); if (r != null && PKG.contentEquals(r.getPackageName() == null ? "" : r.getPackageName())) return r; }
        } catch (Exception ignored) { }
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return r != null && r.getPackageName() != null && PKG.contentEquals(r.getPackageName()) ? r : null;
    }
    String dump() {
        StringBuilder sb = new StringBuilder(); AccessibilityNodeInfo r = root(); if (r != null) dump(r, sb, 0);
        String s = sb.length() > 60000 ? sb.substring(0, 60000) : sb.toString();
        return s.replaceAll("(?<![0-9.,])[0-9]{6,}(?![0-9.,])", "######");          // via i numeri di conto
    }
    private static void dump(AccessibilityNodeInfo n, StringBuilder sb, int d) {
        if (n == null || d > 40) return;
        Rect r = new Rect(); n.getBoundsInScreen(r);
        for (int i = 0; i < d; i++) sb.append(' ');
        sb.append(n.getClassName()).append(' ').append(r.toShortString()); if (n.isEditable()) sb.append(" EDIT"); if (n.isClickable()) sb.append(" CLICK");
        sb.append(" \"").append(Auto.txt(n)).append("\" ").append(n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName()).append('\n');
        for (int i = 0; i < n.getChildCount(); i++) dump(n.getChild(i), sb, d + 1);
    }
}
