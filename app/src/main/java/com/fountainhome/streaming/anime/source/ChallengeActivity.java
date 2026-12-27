package com.fountainhome.streaming.anime.source;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * The window for a site's check: a real browser page that can only go to the site that asked.
 * A redirect to anything else is blocked (and reported when the window closes), pop-ups never open, and the window
 * closes itself when the check is passed. A second request for the same check reuses this window.
 */
public class ChallengeActivity extends Activity {
    private WebView web;
    private ProgressBar bar;
    private TextView status;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String url;
    private boolean ended;
    private int okPolls, blocked;
    private String foreignHost;
    private long openedAt;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (ended || web == null) return;
            web.evaluateJavascript("(document.title||'')+' '+(document.body?document.body.innerText.substring(0,600):'')", value -> {
                if (ended || value == null || web == null) return;
                boolean check = Challenge.looksLikeCheck(value);
                String here = String.valueOf(web.getUrl());
                String ck = CookieManager.getInstance().getCookie(here.startsWith("http") && Challenge.sameSite(url, here) ? here : url);
                boolean pass = ck != null && ck.contains("cf_clearance");   // DDoS-Guard cookies are handed out to every visitor: those need a normal page instead
                boolean real = !check && web.getProgress() >= 100 && value.length() > 40 && Challenge.sameSite(url, String.valueOf(web.getUrl()));
                okPolls = (pass && !check) || real ? okPolls + 1 : 0;
                if (okPolls >= (pass ? 1 : 3)) { end(true); return; }
                long wait = System.currentTimeMillis() - openedAt;
                if (foreignHost != null && status != null) status.setText("The site tried to send this page to " + foreignHost + ". It was blocked. Tap Reload.");
                else if (wait > 25000 && status != null) status.setText("Taking a while? Tap Reload. The page closes by itself when the check is done.");
            });
            ui.postDelayed(this, 1000);
        }
    };

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        url = getIntent().getStringExtra("url");
        if (url == null || !Challenge.covers(url)) { finish(); return; }
        openedAt = System.currentTimeMillis();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        status = new TextView(this);
        status.setText("Opening the site\u2026 the check appears in a moment. This closes by itself when it is done.");
        status.setTextColor(Color.WHITE); status.setTextSize(14); status.setPadding(32, 40, 32, 16); status.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 8));
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        // the default identity says "embedded WebView", which these checks answer with a loop; use the plain browser identity
        s.setUserAgentString(Challenge.cleanUa(s.getUserAgentString()));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setBackgroundColor(Color.BLACK);
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (!r.isForMainFrame()) return false;
                if (!u.startsWith("http") || !Challenge.sameSite(url, u)) { foreignHost = Challenge.host(u) != null ? Challenge.host(u) : "another site"; blocked++; return true; }
                return false;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {
                if (bar == null) return;
                bar.setProgress(p);
                bar.setVisibility(p >= 100 ? android.view.View.GONE : android.view.View.VISIBLE);
            }
        });
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout row = new LinearLayout(this);
        Button reload = new Button(this);
        reload.setText("Reload");
        reload.setOnClickListener(v -> { if (web != null) { foreignHost = null; web.loadUrl(url, java.util.Collections.singletonMap("X-Requested-With", "")); } });
        row.addView(reload, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button cancel = new Button(this);
        cancel.setText("Cancel");
        cancel.setOnClickListener(v -> end(false));
        row.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        web.loadUrl(url, java.util.Collections.singletonMap("X-Requested-With", ""));
        ui.postDelayed(poll, 2500);
    }

    /** Asked for again while open (another request needs the same check): keep this page as it is. */
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); }

    private void end(boolean ok) {
        if (ended) return;
        ended = true;
        ui.removeCallbacks(poll);
        // closed with a blocked redirect on the way: say so, instead of looking like a plain cancel
        String why = !ok && foreignHost != null ? "The site sent the browser to " + foreignHost + " (blocked)" : null;
        Challenge.finished(getApplicationContext(), url, ok, web != null ? web.getSettings().getUserAgentString() : null, why, web != null ? web.getUrl() : null);
        finish();
    }

    @Override public void onBackPressed() { end(false); }

    @Override protected void onDestroy() {
        if (!ended && isFinishing()) { ended = true; Challenge.finished(getApplicationContext(), url == null ? "" : url, false, null, null); }   // a rotation or system restart is not a cancel
        ui.removeCallbacks(poll);
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }
}
