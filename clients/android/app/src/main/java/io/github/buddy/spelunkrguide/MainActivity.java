package io.github.buddy.spelunkrguide;

import android.app.Activity;
import android.app.UiModeManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String LOCAL_HOST = "appassets.androidplatform.net";
    private static final String BROADCAST_ORIGIN = "https://spelunkr.tv";
    private static final Pattern BROADCAST_PATH = Pattern.compile("^/broadcast/[a-zA-Z0-9_./-]+\\.json$");
    private WebView web;
    private boolean resumed;
    private boolean television;
    private boolean watching;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        UiModeManager mode = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        television = mode != null && mode.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(28, 10, 87));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(root);
        applyFullscreen();
        try {
            web = new WebView(this);
        } catch (RuntimeException missingWebView) {
            TextView message = new TextView(this);
            message.setText(R.string.missing_webview);
            message.setTextColor(Color.YELLOW);
            message.setPadding(40, 60, 40, 40);
            root.addView(message);
            return;
        }
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.setBackgroundColor(Color.rgb(28, 10, 87));
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportZoom(false);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        WebViewAssetLoader assets = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        web.setWebChromeClient(new WebChromeClient());
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "SpelunkrNative",
                    Collections.singleton("https://" + LOCAL_HOST),
                    (view, message, origin, mainFrame, reply) -> {
                        if (!mainFrame) return;
                        try {
                            JSONObject data = new JSONObject(message.getData());
                            if ("watch-mode".equals(data.optString("type"))) {
                                watching = data.optBoolean("enabled");
                                applyFullscreen();
                            }
                        } catch (JSONException ignored) { /* Only the bundled client sends commands. */ }
                    });
        }
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("https".equals(uri.getScheme()) && LOCAL_HOST.equals(uri.getHost())
                        && uri.getPath() != null && uri.getPath().startsWith("/broadcast/")) {
                    return fetchBroadcast(uri.getPath(), request.getMethod());
                }
                return assets.shouldInterceptRequest(uri);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if ("https".equals(uri.getScheme()) && LOCAL_HOST.equals(uri.getHost())) return false;
                if ("https".equals(uri.getScheme())) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); }
                    catch (ActivityNotFoundException ignored) { Toast.makeText(MainActivity.this, uri.toString(), Toast.LENGTH_LONG).show(); }
                }
                return true;
            }
        });
        web.requestFocus();
        web.loadUrl("https://" + LOCAL_HOST + "/assets/web/index.html?native=android" + (television ? "&tv=1" : ""));
        // Audio focus is left to the WebView: its own focus request used to arrive here as a 'loss', which suspended the
        // broadcast and cancelled the tune in a loop, so video never started.
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::back);
    }

    /** Serves /broadcast/*.json on the app's own origin by reading the same file from spelunkr.tv, so no CORS applies. */
    private static WebResourceResponse fetchBroadcast(String path, String method) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        if (!"GET".equals(method) || path.contains("..") || !BROADCAST_PATH.matcher(path).matches()) {
            return new WebResourceResponse("text/plain", "utf-8", 400, "Bad Request", headers, new java.io.ByteArrayInputStream(new byte[0]));
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(BROADCAST_ORIGIN + path).openConnection();
            connection.setConnectTimeout(10000);
            connection.setReadTimeout(12000);
            connection.setRequestProperty("Accept", "application/json");
            int status = connection.getResponseCode();
            InputStream body = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
            if (body == null) body = new java.io.ByteArrayInputStream(new byte[0]);
            String reason = connection.getResponseMessage();
            return new WebResourceResponse("application/json", "utf-8", status,
                    reason == null || reason.isEmpty() ? "OK" : reason, headers, body);
        } catch (IOException offline) {
            if (connection != null) connection.disconnect();
            return new WebResourceResponse("text/plain", "utf-8", 502, "Bad Gateway", headers, new java.io.ByteArrayInputStream(new byte[0]));
        }
    }

    private void call(String method) {
        if (web != null) web.evaluateJavascript("window.spelunkr && window.spelunkr." + method + "()", null);
    }

    private void applyFullscreen() {
        boolean full = television || watching;
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (full) controller.hide(WindowInsets.Type.systemBars());
                else controller.show(WindowInsets.Type.systemBars());
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(full
                    ? View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    : View.SYSTEM_UI_FLAG_VISIBLE);
        }
        getWindow().getDecorView().requestApplyInsets();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) applyFullscreen();
    }

    private void action(String key) {
        if (web != null) web.evaluateJavascript("window.spelunkr && window.spelunkr.action('" + key + "')", null);
    }

    private void back() {
        if (web == null) { finish(); return; }
        web.evaluateJavascript("window.spelunkr ? window.spelunkr.handleBack() : false",
                handled -> { if (!"true".equals(handled)) finish(); });
    }

    @Override public void onBackPressed() { back(); }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        String key;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_CHANNEL_UP: key = "up"; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_CHANNEL_DOWN: key = "down"; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: key = "left"; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: key = "right"; break;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MEDIA_PLAY: case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: key = "ok"; break;
            case KeyEvent.KEYCODE_MENU: case KeyEvent.KEYCODE_INFO: key = "help"; break;
            case KeyEvent.KEYCODE_TV_ZOOM_MODE: key = "picture"; break;
            default: return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) action(key);
        return true;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        applyFullscreen();
        if (web != null) { web.onResume(); call("resume"); }
    }

    @Override protected void onPause() {
        resumed = false;
        call("suspend");
        if (web != null) web.onPause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (web != null) { web.stopLoading(); web.destroy(); web = null; }
        super.onDestroy();
    }
}
