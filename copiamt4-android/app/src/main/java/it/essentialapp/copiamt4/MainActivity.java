package it.essentialapp.copiamt4;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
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

public class MainActivity extends Activity {
    private WebView web;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); int bg = Color.parseColor("#0A0C12"); getWindow().setStatusBarColor(bg); getWindow().setNavigationBarColor(bg);
        web = new WebView(this); web.setBackgroundColor(bg); web.getSettings().setJavaScriptEnabled(true); web.getSettings().setTextZoom(100);
        web.setWebViewClient(new WebViewClient() { @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; } });
        web.addJavascriptInterface(new Api(), "App"); setContentView(web); web.loadUrl("file:///android_asset/index.html");
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
    }
    @Override protected void onResume() { super.onResume(); web.onResume(); web.evaluateJavascript("window.draw&&draw()", null); }
    @Override protected void onDestroy() { web.destroy(); super.onDestroy(); }

    class Api {
        private SharedPreferences s() { return Gate.sp(getApplicationContext()); }
        @JavascriptInterface public String state() {
            try {
                String l = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners"); PowerManager p = getSystemService(PowerManager.class); NotificationManager n = getSystemService(NotificationManager.class);
                return new JSONObject().put("listen", l != null && l.contains(getPackageName() + "/")).put("acc", Mt4.instance != null).put("bat", p != null && p.isIgnoringBatteryOptimizations(getPackageName())).put("notif", n != null && n.areNotificationsEnabled())
                        .put("mode", s().getInt("mode", 0)).put("risk", s().getFloat("risk", 1.5f)).put("tested", s().getBoolean("tested", false)).put("last", s().getString("last", "")).put("lastT", s().getLong("lastT", 0) == 0 ? "" : Gate.hm(s().getLong("lastT", 0))).put("log", s().getString("log", "")).toString();
            } catch (Exception e) { return "{}"; }
        }
        @JavascriptInterface public String setMode(int m) {
            if (m == Gate.REAL && !s().getBoolean("tested", false)) return "Prima fai una prova riuscita.";
            SharedPreferences.Editor e = s().edit().putInt("mode", m).remove("p0t").remove("p1t"); if (m == Gate.REAL) e.remove("peak"); e.apply(); Gate.log(getApplicationContext(), m == 2 ? "Copia automatica ACCESA" : m == 1 ? "Solo prova" : "Copia automatica spenta"); return "";
        }
        @JavascriptInterface public void setRisk(double r) { if (r >= 0.5 && r <= 2) s().edit().putFloat("risk", (float) r).apply(); }
        @JavascriptInterface public String test(int dir) { return Gate.test(getApplicationContext(), dir > 0 ? 1 : -1); }
        @JavascriptInterface public void share() { go(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s().getString("tech", "Nessun dettaglio")), "Condividi dettagli")); }
        @JavascriptInterface public void openListen() { Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS); if (Build.VERSION.SDK_INT >= 30) i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, new ComponentName(MainActivity.this, Listen.class).flattenToString()); go(i); }
        @JavascriptInterface public void openAcc() { go(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        @JavascriptInterface public void openInfo() { go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
        @SuppressLint("BatteryLife") @JavascriptInterface public void openBat() { go(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
        private void go(Intent i) { runOnUiThread(() -> { try { startActivity(i); } catch (Exception e) { try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception ignored) { } } }); }
    }
}
