package it.essentialapp.zonebreakeven;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private WebView web; private final ExecutorService trendX = Executors.newSingleThreadExecutor(), zoneX = Executors.newSingleThreadExecutor();

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Color.parseColor("#0A0C12")); getWindow().setNavigationBarColor(Color.parseColor("#0A0C12"));
        web = new WebView(this); web.setBackgroundColor(Color.parseColor("#0A0C12"));
        web.getSettings().setJavaScriptEnabled(true); web.getSettings().setDomStorageEnabled(true); web.getSettings().setTextZoom(100);
        web.setWebViewClient(new WebViewClient() { @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; } });
        web.addJavascriptInterface(new Api(), "App");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
        Core.channel(this); Core.from(this); Core.schedule(this, 0);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }
    @Override protected void onResume() { super.onResume(); web.onResume(); js("UI.resume()"); }
    @Override protected void onPause() { js("UI.pause()"); super.onPause(); }
    @Override protected void onDestroy() { trendX.shutdownNow(); zoneX.shutdownNow(); web.destroy(); web = null; super.onDestroy(); }

    private void js(String s) { runOnUiThread(() -> { if (web != null) web.evaluateJavascript("window.UI&&" + s, null); }); }
    private void err(String tab, Throwable e) { js("UI.error('" + tab + "'," + JSONObject.quote(e instanceof java.io.IOException ? "Prezzi non disponibili: controlla internet" : "Errore: " + e.getMessage()) + ")"); }

    class Api {
        @JavascriptInterface public void trend() {
            try { trendX.execute(() -> { try { js("UI.trend(" + Core.trend(getApplicationContext()) + ")"); } catch (Throwable e) { err("t", e); } }); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void zone(String sym, String tf, int sec, boolean top, int depth, boolean be, double cost, boolean rel, int req) {
            if (!sym.matches("[A-Z]{5,12}") || !tf.matches("1m|5m|15m|1h")) return;
            try { zoneX.execute(() -> { try {
                List<Trend.Bar> b = new ArrayList<>(Data.zone(sym, tf, sec)); long now = Core.now(); Trend.Bar cur = null;
                if (!b.isEmpty() && b.get(b.size() - 1).t + sec > now) cur = b.remove(b.size() - 1);          // la candela in corso non genera segnali
                js("UI.zone(" + req + "," + Zone.json(b, cur, Zone.run(b, top, Math.max(2, Math.min(12, depth)), be, cost, rel), now) + ")");
            } catch (Throwable e) { err("z", e); } }); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void eth() {
            try { trendX.execute(() -> { try { js("UI.eth(" + Core.eth(getApplicationContext()) + ")"); } catch (Throwable e) { err("e", e); } }); } catch (Exception ignored) { }
        }
        @JavascriptInterface public void setStart(double sec) { Core.setFrom(getApplicationContext(), (long) sec); trend(); eth(); }
        @JavascriptInterface public void setMode(int m) {
            Context c = getApplicationContext(); int v = Math.max(0, Math.min(2, m));
            Core.sp(c).edit().putInt("mode", v).putFloat("picco", 0).putLong("sigDone", Core.sp(c).getLong("sigT", 0)).apply();       // i segnali gia' passati non contano
            Core.log(c, "Apertura automatica: " + (v == 0 ? "spenta" : v == 1 ? "prova" : "INVIO VERO"));
        }
        @JavascriptInterface public void setSaldo(double v) { if (v >= 10 && v <= 100000) Core.sp(getApplicationContext()).edit().putFloat("saldo", (float) v).apply(); }
        @JavascriptInterface public void testMt4() { Auto.test(getApplicationContext()); }
        @JavascriptInterface public String auto() {
            android.content.SharedPreferences s = Core.sp(getApplicationContext());
            return "{\"mode\":" + s.getInt("mode", 0) + ",\"saldo\":" + s.getFloat("saldo", 250) + ",\"on\":" + (Mt4.instance != null) + ",\"rec\":" + !s.getString("mt4log", "").isEmpty() + ",\"log\":" + JSONObject.quote(s.getString("log", "")) + "}";
        }
        @JavascriptInterface public void openAccess() { go(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        @JavascriptInterface public void openApp() { go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
        @JavascriptInterface public void shareLog() {
            go(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Core.sp(getApplicationContext()).getString("mt4log", "")), "Condividi registrazione"));
        }
        @JavascriptInterface public void setAlerts(boolean on) { Core.sp(getApplicationContext()).edit().putBoolean("alerts", on).apply(); }
        @JavascriptInterface public String status() {
            PowerManager p = getSystemService(PowerManager.class); NotificationManager n = getSystemService(NotificationManager.class);
            return "{\"alerts\":" + Core.sp(getApplicationContext()).getBoolean("alerts", true) + ",\"notif\":" + (n != null && n.areNotificationsEnabled()) + ",\"battery\":" + (p != null && p.isIgnoringBatteryOptimizations(getPackageName())) + "}";
        }
        @JavascriptInterface public void openNotif() { go(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())); }
        @SuppressLint("BatteryLife")
        @JavascriptInterface public void openBattery() { go(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
        private void go(Intent i) { runOnUiThread(() -> { try { startActivity(i); } catch (Exception e) { try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) { } } }); }
    }
}
