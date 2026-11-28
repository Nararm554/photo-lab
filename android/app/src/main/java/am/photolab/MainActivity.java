package am.photolab;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private static final int PICK_IMAGE = 1;
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private Uri pendingShared;
    private boolean pageReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#141313"));
        getWindow().setNavigationBarColor(Color.parseColor("#141313"));

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#141313"));
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);

        web.addJavascriptInterface(new Bridge(), "AndroidBridge");

        web.setWebViewClient(new WebViewClient() {
            // Внешние ссылки (например, на сайт Anthropic) открываем в браузере
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest req) {
                Uri u = req.getUrl();
                String scheme = u.getScheme();
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, u));
                    } catch (Exception ignored) {
                    }
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                deliverShared();
            }
        });

        // Выбор фото для <input type="file">
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                try {
                    startActivityForResult(Intent.createChooser(i, "Выберите фото"), PICK_IMAGE);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });

        handleIntent(getIntent());

        if (savedInstanceState != null) {
            web.restoreState(savedInstanceState);
        } else {
            web.loadUrl("file:///android_asset/index.html");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
        deliverShared();
    }

    private void handleIntent(Intent intent) {
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) pendingShared = u;
        }
    }

    // Фото, которым поделились из галереи, передаём в редактор
    private void deliverShared() {
        if (!pageReady || pendingShared == null) return;
        Uri u = pendingShared;
        pendingShared = null;
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return;
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[64 * 1024];
            int n;
            while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
            String mime = getContentResolver().getType(u);
            if (mime == null) mime = "image/jpeg";
            String data = "data:" + mime + ";base64," + Base64.encodeToString(buf.toByteArray(), Base64.NO_WRAP);
            web.evaluateJavascript("window.photoLabOpen&&window.photoLabOpen('" + data + "')", null);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_IMAGE && fileCallback != null) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }

    /** Мост для JavaScript: сохранение готового фото в галерею (Pictures/Фотолаборатория). */
    class Bridge {
        private android.content.SharedPreferences prefs() {
            return getSharedPreferences("narredactor", MODE_PRIVATE);
        }

        @JavascriptInterface
        public String getPref(String key) {
            return prefs().getString(key, "");
        }

        @JavascriptInterface
        public void setPref(String key, String value) {
            prefs().edit().putString(key, value == null ? "" : value).apply();
        }

        /** POST-запрос к ИИ (Gemini или Claude) в фоне; ответ уходит в window.__aiCb(id, httpCode, text). */
        @JavascriptInterface
        public void httpPost(final String id, final String url, final String headersJson, final String body) {
            new Thread(() -> {
                int code;
                String text;
                try {
                    if (!url.startsWith("https://generativelanguage.googleapis.com/") && !url.startsWith("https://api.anthropic.com/")) {
                        throw new Exception("адрес не разрешён");
                    }
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setRequestMethod("POST");
                    c.setDoOutput(true);
                    c.setConnectTimeout(30000);
                    c.setReadTimeout(240000);
                    org.json.JSONObject h = new org.json.JSONObject(headersJson);
                    java.util.Iterator<String> keys = h.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        c.setRequestProperty(k, h.getString(k));
                    }
                    try (OutputStream o = c.getOutputStream()) {
                        o.write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    if (in != null) {
                        byte[] chunk = new byte[16 * 1024];
                        int n;
                        while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
                        in.close();
                    }
                    text = buf.toString("UTF-8");
                } catch (Exception e) {
                    code = -1;
                    text = "{\"error\":{\"message\":" + org.json.JSONObject.quote(String.valueOf(e.getMessage())) + "}}";
                }
                final String js = "window.__aiCb&&window.__aiCb(" + org.json.JSONObject.quote(id) + ","
                        + code + "," + org.json.JSONObject.quote(text)
                        .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029") + ")";
                runOnUiThread(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /** GET-запрос (список моделей Gemini); ответ уходит в window.__aiCb(id, httpCode, text). */
        @JavascriptInterface
        public void httpGet(final String id, final String url, final String headersJson) {
            new Thread(() -> {
                int code;
                String text;
                try {
                    if (!url.startsWith("https://generativelanguage.googleapis.com/")) {
                        throw new Exception("адрес не разрешён");
                    }
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setConnectTimeout(30000);
                    c.setReadTimeout(60000);
                    org.json.JSONObject h = new org.json.JSONObject(headersJson);
                    java.util.Iterator<String> keys = h.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        c.setRequestProperty(k, h.getString(k));
                    }
                    code = c.getResponseCode();
                    InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    if (in != null) {
                        byte[] chunk = new byte[16 * 1024];
                        int n;
                        while ((n = in.read(chunk)) > 0) buf.write(chunk, 0, n);
                        in.close();
                    }
                    text = buf.toString("UTF-8");
                } catch (Exception e) {
                    code = -1;
                    text = "{}";
                }
                final String js = "window.__aiCb&&window.__aiCb(" + org.json.JSONObject.quote(id) + ","
                        + code + "," + org.json.JSONObject.quote(text)
                        .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029") + ")";
                runOnUiThread(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        /** Сохранение готового фото в галерею (Pictures/NarRedactor). */
        @JavascriptInterface
        public boolean saveImage(String dataUrl, String fileName) {
            try {
                int comma = dataUrl.indexOf(',');
                int semi = dataUrl.indexOf(';');
                String mime = (semi > 5) ? dataUrl.substring(5, semi) : "image/jpeg";
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);

                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                v.put(MediaStore.Images.Media.MIME_TYPE, mime);
                v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/NarRedactor");
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (uri == null) return false;
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) return false;
                    out.write(bytes);
                }
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
