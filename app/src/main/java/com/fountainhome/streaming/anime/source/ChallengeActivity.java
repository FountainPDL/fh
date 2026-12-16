package com.fountainhome.streaming.anime.source;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A real browser page for a site's "prove you are human" check. Closes itself when the check is passed. */
public class ChallengeActivity extends Activity {
    private WebView web;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private String url;
    private boolean ended;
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
                if (!challenge && ck != null && !ck.isEmpty() && web.getProgress() >= 100) end(true);
            });
            ui.postDelayed(this, 1500);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        url = getIntent().getStringExtra("url");
        if (url == null) { finish(); return; }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        TextView t = new TextView(this);
        t.setText("Complete the check below. This closes by itself when it is done.");
        t.setTextColor(Color.WHITE); t.setTextSize(14); t.setPadding(32, 40, 32, 24); t.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient());
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        Button cancel = new Button(this);
        cancel.setText("Cancel");
        cancel.setOnClickListener(v -> end(false));
        root.addView(cancel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        web.loadUrl(url);
        ui.postDelayed(poll, 2500);
    }

    private void end(boolean ok) {
        if (ended) return;
        ended = true;
        ui.removeCallbacks(poll);
        Challenge.finished(getApplicationContext(), url, ok, web != null ? web.getSettings().getUserAgentString() : null);
        finish();
    }

    @Override public void onBackPressed() { end(false); }

    @Override protected void onDestroy() {
        if (!ended) { ended = true; Challenge.finished(getApplicationContext(), url, false, null); }
        ui.removeCallbacks(poll);
        if (web != null) { web.destroy(); web = null; }
        super.onDestroy();
    }
}
