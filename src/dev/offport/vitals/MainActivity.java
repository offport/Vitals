package dev.offport.vitals;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Thin wrapper: shows assets/index.html and hands it the phone's figures through window.phone. */
public class MainActivity extends Activity {
    private WebView web;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private Queries queries;
    private volatile int startTab;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        queries = new Queries(this);
        getWindow().setStatusBarColor(0xFF000000);
        getWindow().setNavigationBarColor(0xFF000000);
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(0xFF000000);
        box.setFitsSystemWindows(true);          // keeps the page clear of the status and navigation bars
        web = new WebView(this);
        web.setBackgroundColor(0xFF000000);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "phone");
        box.addView(web);
        setContentView(box);
        startTab = Math.max(0, getIntent().getIntExtra("tab", 0));
        web.loadUrl("file:///android_asset/index.html");

        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        try { startForegroundService(new Intent(this, Sampler.class)); } catch (Exception ignored) { }
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        int tab = i.getIntExtra("tab", -1);
        if (tab >= 0) startTab = tab;            // the page may still be loading: it asks for this when it starts
        if (tab >= 0) web.evaluateJavascript("window.showTab && showTab(" + tab + ")", null);
    }

    @Override protected void onResume() { super.onResume(); Sampler.uiVisible = true; web.onResume(); }

    @Override protected void onPause() { super.onPause(); Sampler.uiVisible = false; web.onPause(); }

    @Override protected void onDestroy() { super.onDestroy(); bg.shutdownNow(); queries.close(); web.destroy(); }

    /** The only things the page can ask for. Everything is read-only. */
    final class Bridge {
        @JavascriptInterface public int startTab() { return startTab; }

        @JavascriptInterface public String snapshot() { return queries.snapshot(); }

        @JavascriptInterface public String history(String windowMs) {
            long w;
            try { w = Long.parseLong(windowMs); } catch (Exception e) { w = 3600_000L; }
            return queries.history(Math.max(60_000L, Math.min(w, Store.HIST_KEEP)));
        }

        /** Slower look-ups run in the background; the answer arrives in the page as deliver(what, data). */
        @JavascriptInterface public void ask(final String what) {
            bg.execute(() -> {
                final String json;
                switch (what) {
                    case "topcpu": json = queries.topCpu(); break;
                    case "topmem": json = queries.topMem(); break;
                    case "apps": json = queries.apps(); break;
                    case "services": json = queries.services(); break;
                    default: return;
                }
                web.post(() -> web.evaluateJavascript("window.deliver && deliver(" + JSONObject.quote(what) + "," + json + ")", null));
            });
        }
    }
}
