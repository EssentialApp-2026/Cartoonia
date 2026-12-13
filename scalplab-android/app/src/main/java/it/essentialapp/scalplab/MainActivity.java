package it.essentialapp.scalplab;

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
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewAssetLoader;

public class MainActivity extends Activity {
    private WebView web;
    private boolean askedBattery = false;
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
        web.addJavascriptInterface(new Bridge(), "Android");

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
        beatHandler.postDelayed(beat, 3000);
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
        stopService(new Intent(this, RobotService.class));
        if (web != null) web.destroy();
        super.onDestroy();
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
        public void status(String text) { RobotService.status(MainActivity.this, text); }

        @JavascriptInterface
        public void notify(String title, String text) { RobotService.alert(MainActivity.this, title, text); }
    }
}
