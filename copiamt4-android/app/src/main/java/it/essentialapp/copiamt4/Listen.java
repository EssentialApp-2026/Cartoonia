package it.essentialapp.copiamt4;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/** Legge solo le notifiche di MetaTrader 4 e 5. */
public class Listen extends NotificationListenerService {
    static volatile boolean on = false;
    @Override public void onListenerConnected() {
        on = true;
        try { for (StatusBarNotification n : getActiveNotifications()) read(n); } catch (Exception ignored) { }
    }
    @Override public void onListenerDisconnected() { on = false; }
    @Override public void onNotificationPosted(StatusBarNotification n) { try { read(n); } catch (Exception ignored) { } }

    private void read(StatusBarNotification n) {
        String p = n.getPackageName(); if (!p.equals(Mt4.PKG) && !p.equals("net.metaquotes.metatrader5")) return;
        Bundle x = n.getNotification().extras; StringBuilder s = new StringBuilder();
        for (String k : new String[]{Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT}) if (x.getCharSequence(k) != null) s.append(x.getCharSequence(k)).append('\n');
        CharSequence[] l = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES); if (l != null) for (CharSequence c : l) s.append(c).append('\n');
        Parcelable[] m = x.getParcelableArray(Notification.EXTRA_MESSAGES); if (m != null) for (Parcelable q : m) if (q instanceof Bundle && ((Bundle) q).getCharSequence("text") != null) s.append(((Bundle) q).getCharSequence("text")).append('\n');
        if (s.length() > 0) Gate.message(getApplicationContext(), p.endsWith("5") ? "MT5" : "MT4", s.toString(), n.getPostTime() / 1000);
    }
}
