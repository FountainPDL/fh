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
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * A real browser page for a site's "prove you are human" check. It opens once, shows that it is loading, and closes
 * itself when the check is passed. A second request for the same check reuses this window instead of opening another.
 */
public class ChallengeActivity extends Activity {
    private WebView web;
    private ProgressBar bar;
    private TextView status;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String url;
    private boolean ended;
    private int clearPolls;
    private long openedAt;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (ended || web == null) return;
            web.evaluateJavascript("(document.title||'')+' '+(document.body?document.body.innerText.substring(0,600):'')", value -> {
                if (ended || value == null) return;
                String v = value.toLowerCase();
                boolean challenge = v.contains("just a moment") || v.contains("attention required") || v.contains("checking your browser")
                    || v.contains("ddos-guard") || v.contains("verify you are human") || v.contains("verifying you are human")
                    || v.contains("performing security verification") || v.contains("enable javascript and cookies");
                String ck = CookieManager.getInstance().getCookie(url);
                boolean cleared = ck != null && ck.contains("cf_clearance");
                // passed: the site's own pass cookie is there, or the page has been a normal page for three checks in a row
                boolean normal = !challenge && ck != null && !ck.isEmpty() && web != null && web.getProgress() >= 100 && v.length() > 40;
                clearPolls = (normal || (cleared && !challenge)) ? clearPolls + 1 : 0;
                if (clearPolls >= (cleared ? 1 : 3)) { end(true); return; }
                long wait = System.currentTimeMillis() - openedAt;
                if (wait > 25000 && status != null) status.setText("Taking a while? Tap Reload. The page closes by itself when the check is done.");
            });
            ui.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        url = getIntent().getStringExtra("url");
        if (url == null) { finish(); return; }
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
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        // the default identity says "embedded WebView", which these checks answer with a loop; use the plain browser identity
        s.setUserAgentString(Challenge.cleanUa(s.getUserAgentString()));
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setBackgroundColor(Color.BLACK);
        web.setWebViewClient(new WebViewClient());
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
        reload.setOnClickListener(v -> { if (web != null) web.loadUrl(url); });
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
        Challenge.finished(getApplicationContext(), url, ok, web != null ? web.getSettings().getUserAgentString() : null);
        finish();
    }

    @Override public void onBackPressed() { end(false); }

    @Override protected void onDestroy() {
        if (!ended && isFinishing()) { ended = true; Challenge.finished(getApplicationContext(), url, false, null); }   // a rotation or system restart is not a cancel
        ui.removeCallbacks(poll);
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }
}
