package be.sm08p.assistant;

import android.annotation.SuppressLint;
import android.content.Context;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Shows the pages in assets/web. They never open anything from the internet. */
final class Web {
    private static final String PAGES = "file:///android_asset/web/";

    private Web() {
    }

    /** Opens a page, which can call the given object as "Tablet". Throws when Android has no WebView. */
    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"}) // Only our own pages.
    static WebView open(Context context, String page, Object tablet, final Runnable crashed) {
        WebView web = new WebView(context);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setBlockNetworkLoads(true);
        settings.setTextZoom(100);
        web.setBackgroundColor(0xFF03112C);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setHapticFeedbackEnabled(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            @SuppressWarnings("deprecation") // Called on all versions.
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true; // The pages have no links of their own.
            }

            /** Without this, Android stops the whole app when the page runs out of memory. */
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                crashed.run();
                return true;
            }
        });
        web.addJavascriptInterface(tablet, "Tablet");
        web.loadUrl(PAGES + page);
        return web;
    }

    /** Calls a function of the page. The value has to be JSON. */
    static void call(WebView web, String function, String json) {
        // These two are allowed in JSON, but not in scripts on older versions.
        String safe = json.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        web.evaluateJavascript("App." + function + "(" + safe + ")", null);
    }
}
