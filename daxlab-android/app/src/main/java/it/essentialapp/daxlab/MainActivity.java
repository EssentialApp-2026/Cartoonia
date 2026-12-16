package it.essentialapp.daxlab;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.content.SharedPreferences;
import android.util.Base64;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKeys;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import java.util.Iterator;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewAssetLoader;

public class MainActivity extends Activity {
    private WebView web;
    private boolean askedBattery = false;
    private ValueCallback<Uri[]> fileCb;
    private static final int PICK = 77;
    private final ExecutorService net = Executors.newFixedThreadPool(3);
    // Battito nativo: ogni secondo chiama la pagina, anche quando Android rallenta i timer della pagina in background
    private final Handler beatHandler = new Handler(Looper.getMainLooper());
    private final Runnable beat = new Runnable() {
        @Override public void run() {
            if (web != null) web.evaluateJavascript("window.__tick&&window.__tick()", null);
            beatHandler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        web = new WebView(this);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);

        // Il renderer della pagina mantiene priorita' alta anche quando l'app non e' visibile
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }
        });
        // scelta di un file (storico esportato da MT5) dalla pagina
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(Intent.createChooser(i, "Storico MT5 (CSV)"), PICK); }
                catch (Exception e) { fileCb = null; return false; }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Android");

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
        beatHandler.postDelayed(beat, 3000);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK && fileCb != null) {
            Uri[] r = null;
            if (res == RESULT_OK && data != null && data.getData() != null) r = new Uri[]{data.getData()};
            fileCb.onReceiveValue(r);
            fileCb = null;
        }
    }

    // Volutamente NON chiamiamo web.onPause() / pauseTimers(): la pagina deve continuare a lavorare in background.
    @Override
    protected void onPause() { super.onPause(); }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) { web.onResume(); web.resumeTimers(); }
    }

    // Il tasto Indietro manda l'app in background invece di chiuderla
    @Override
    public void onBackPressed() { moveTaskToBack(true); }

    @Override
    protected void onDestroy() {
        beatHandler.removeCallbacks(beat);
        net.shutdownNow();
        stopService(new Intent(this, RobotService.class));
        if (web != null) web.destroy();
        super.onDestroy();
    }

    private SharedPreferences secure() throws Exception {
        String alias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC);
        return EncryptedSharedPreferences.create("cap_secure", alias, this,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
    }

    private void askBatteryExemption() {
        if (askedBattery) return;
        askedBattery = true;
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        } catch (Exception ignored) { }
    }

    class Bridge {
        @JavascriptInterface
        public boolean isApp() { return true; }

        @JavascriptInterface
        public void setRobot(final boolean on) {
            runOnUiThread(() -> {
                Intent i = new Intent(MainActivity.this, RobotService.class);
                if (on) {
                    try { startForegroundService(i); } catch (Exception ignored) { }
                    askBatteryExemption();
                } else {
                    stopService(i);
                }
            });
        }

        @JavascriptInterface
        public void httpGet(final int id, final String url) { httpGetH(id, url, "{}"); }

        // GET https con intestazioni (token di sessione del broker). Risposta in base64 a window.__http
        @JavascriptInterface
        public void httpGetH(final int id, final String url, final String headersJson) {
            net.execute(() -> {
                int code = 0; String b64 = "";
                HttpURLConnection c = null;
                try {
                    if (!url.startsWith("https://")) throw new Exception("solo https");
                    c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(15000); c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) DaxLab/1.0");
                    c.setRequestProperty("Accept", "application/json");
                    try { JSONObject h = new JSONObject(headersJson); Iterator<String> it = h.keys();
                          while (it.hasNext()) { String k = it.next(); c.setRequestProperty(k, h.getString(k)); } } catch (Exception ignored) { }
                    code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    if (in != null) {
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        byte[] buf = new byte[16384]; int n;
                        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                        in.close();
                        b64 = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                    }
                } catch (Exception e) { code = 0; }
                finally { if (c != null) c.disconnect(); }
                final String js = "window.__http&&window.__http(" + id + "," + code + ",'" + b64 + "')";
                runOnUiThread(() -> { if (web != null) web.evaluateJavascript(js, null); });
            });
        }

        // ---- Capital.com (facoltativo): credenziali cifrate sul telefono, mai passate alla pagina ----
        @JavascriptInterface
        public boolean capSave(String email, String key, String pass, boolean demo) {
            try { secure().edit().putString("email", email.trim()).putString("key", key.trim()).putString("pass", pass)
                    .putBoolean("demo", demo).apply(); return true; } catch (Exception e) { return false; }
        }

        @JavascriptInterface
        public void capClear() { try { secure().edit().clear().apply(); } catch (Exception ignored) { } }

        @JavascriptInterface
        public String capInfo() {
            try { SharedPreferences sp = secure(); String em = sp.getString("email", "");
                  JSONObject o = new JSONObject(); o.put("has", !em.isEmpty() && !sp.getString("key", "").isEmpty());
                  String masked = em.length() > 3 ? em.substring(0, 2) + "***" + em.substring(em.indexOf('@') > 0 ? em.indexOf('@') : em.length()) : em;
                  o.put("email", masked); o.put("demo", sp.getBoolean("demo", true)); return o.toString();
            } catch (Exception e) { return "{\"has\":false}"; }
        }

        // Apre la sessione API: restituisce a window.__cap(id, codice, cst, token, base, messaggio_base64)
        @JavascriptInterface
        public void capLogin(final int id) {
            net.execute(() -> {
                int code = 0; String cst = "", tok = "", base = "", msg = "";
                HttpURLConnection c = null;
                try {
                    SharedPreferences sp = secure();
                    base = sp.getBoolean("demo", true) ? "https://demo-api-capital.backend-capital.com" : "https://api-capital.backend-capital.com";
                    JSONObject body = new JSONObject();
                    body.put("identifier", sp.getString("email", "")); body.put("password", sp.getString("pass", "")); body.put("encryptedPassword", false);
                    c = (HttpURLConnection) new URL(base + "/api/v1/session").openConnection();
                    c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(15000); c.setReadTimeout(20000);
                    c.setRequestProperty("Content-Type", "application/json");
                    c.setRequestProperty("X-CAP-API-KEY", sp.getString("key", ""));
                    OutputStream os = c.getOutputStream(); os.write(body.toString().getBytes(StandardCharsets.UTF_8)); os.close();
                    code = c.getResponseCode();
                    if (code == 200) { cst = c.getHeaderField("CST"); tok = c.getHeaderField("X-SECURITY-TOKEN"); if (cst == null) cst = ""; if (tok == null) tok = ""; }
                    else { InputStream in = c.getErrorStream(); if (in != null) { ByteArrayOutputStream bo = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
                           while ((n = in.read(b)) > 0) bo.write(b, 0, n); in.close(); msg = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP); } }
                } catch (Exception e) { code = 0; }
                finally { if (c != null) c.disconnect(); }
                final String js = "window.__cap&&window.__cap(" + id + "," + code + ",'" + cst + "','" + tok + "','" + base + "','" + msg + "')";
                runOnUiThread(() -> { if (web != null) web.evaluateJavascript(js, null); });
            });
        }

        @JavascriptInterface
        public void status(String text) { RobotService.status(MainActivity.this, text); }

        @JavascriptInterface
        public void notify(String title, String text) { RobotService.alert(MainActivity.this, title, text); }
    }
}
