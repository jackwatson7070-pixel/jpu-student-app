package com.jpustudent.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

public class MainActivity extends Activity {
    // Render server URL — deploy ke baad yahan apna URL rakho (workflow env se bhi badal sakte ho)
    private static final String APP_URL = "https://jpu-student-app.onrender.com";
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private static final int FILE_REQ = 101;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        CookieManager.getInstance().setAcceptCookie(true);
        web.setWebViewClient(new WebViewClient() {
            private int retries = 0;
            private void retryLater(WebView v) {
                // Free server jaagne me time leta hai aur 502 de sakta hai:
                // Hindi loading page dikhao aur khud dobara try karo, atko mat.
                if (retries >= 24) {
                    v.loadDataWithBaseURL(APP_URL,
                        "<html><body style='font-family:sans-serif;text-align:center;padding:60px 24px'>"
                        + "<h2>Server abhi nahi khul raha</h2>"
                        + "<p>Internet check karke app band karke dobara kholo.</p></body></html>",
                        "text/html", "UTF-8", null);
                    return;
                }
                retries++;
                v.loadDataWithBaseURL(APP_URL,
                    "<html><body style='font-family:sans-serif;text-align:center;padding:60px 24px'>"
                    + "<h2>JPU Student khul raha hai…</h2>"
                    + "<p>Server jaag raha hai, 30-60 second lag sakte hain.<br>Band mat karo, khud khul jayega.</p>"
                    + "<p>Try " + retries + "</p></body></html>",
                    "text/html", "UTF-8", null);
                v.postDelayed(() -> v.loadUrl(APP_URL), 5000);
            }
            @Override public void onReceivedHttpError(WebView v, WebResourceRequest r,
                    android.webkit.WebResourceResponse resp) {
                if (r.isForMainFrame() && resp.getStatusCode() >= 500) retryLater(v);
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r,
                    android.webkit.WebResourceError err) {
                if (r.isForMainFrame()) retryLater(v);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                // University / external sites browser me khulen, app apni site par rahe
                if (u.startsWith(APP_URL)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); }
                catch (Exception e) { Toast.makeText(MainActivity.this, "Link nahi khula", Toast.LENGTH_SHORT).show(); }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = cb;
                Intent i = params.createIntent();
                i.addCategory(Intent.CATEGORY_OPENABLE);
                try { startActivityForResult(i, FILE_REQ); }
                catch (Exception e) { fileCallback = null; return false; }
                return true;
            }
            @Override public void onShowCustomView(View view, CustomViewCallback cb) {
                // Video fullscreen: simple — view ko full screen rakho
                setContentView(view);
                view.setOnClickListener(x -> { setContentView(web); cb.onCustomViewHidden(); });
            }
            @Override public void onHideCustomView() { setContentView(web); }
        });
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
            catch (Exception e) { Toast.makeText(this, "Download nahi khula", Toast.LENGTH_SHORT).show(); }
        });
        if (saved == null) web.loadUrl(APP_URL); else web.restoreState(saved);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == FILE_REQ && fileCallback != null) {
            Uri[] result = null;
            if (res == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    result = new Uri[data.getClipData().getItemCount()];
                    for (int i = 0; i < result.length; i++) result[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) result = new Uri[]{data.getData()};
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); web.saveState(out); }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }
}
