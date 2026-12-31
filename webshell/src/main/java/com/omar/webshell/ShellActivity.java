package com.omar.webshell;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Message;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.PermissionRequest;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The whole of a web copy. The cloner installs this app once per copy under its own package name,
 * so Android itself keeps each copy's cookies, logins and permissions apart.
 */
public class ShellActivity extends Activity {
    private static final int REQ_FILE = 1, REQ_PERM = 2;

    private static final String WIDE_VIEWPORT = "if(window===top)document.addEventListener('DOMContentLoaded',()=>{"
            + "let m=document.querySelector('meta[name=viewport]');"
            + "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m)}"
            + "m.content='width=800'})";

    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest permRequest;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String url;
        boolean desktop;
        try (InputStream in = getAssets().open("site.json")) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            for (int c; (c = in.read()) >= 0; ) buf.write(c);
            JSONObject site = new JSONObject(buf.toString("UTF-8"));
            url = site.getString("url");
            desktop = site.getBoolean("desktop");
        } catch (IOException | JSONException e) {
            throw new IllegalStateException(e);
        }

        web = new WebView(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bg));
        root.addView(web);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setUserAgentString(userAgent(s.getUserAgentString(), desktop));
        if (desktop) {
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
            s.setBuiltInZoomControls(true);
            s.setDisplayZoomControls(false);
            // Desktop pages claim to fit the phone but do not; lay them out wide and zoom out to fit.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, WIDE_VIEWPORT, Collections.singleton("*"));
            }
        }

        // Android 16 no longer calls onBackPressed.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (URLUtil.isNetworkUrl(r.getUrl().toString())) return false;
                String scheme = String.valueOf(r.getUrl().getScheme());
                // App links (intent://, whatsapp://...) would leave the copy and open the original app.
                if (scheme.equals("tel") || scheme.equals("mailto")) openOutside(r.getUrl());
                return true;
            }
        });
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener((link, ua, disposition, mime, length) -> download(link, ua, disposition, mime));
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            Uri u = Uri.parse(url);
            WebViewCompat.addWebMessageListener(web, "cloneDownloads",
                    Collections.singleton(u.getScheme() + "://" + u.getAuthority()),
                    (v, message, origin, mainFrame, reply) -> saveBlob(message.getData()));
        }

        if (state == null || web.restoreState(state) == null) web.loadUrl(url);
    }

    static String userAgent(String base, boolean desktop) {
        String ua = base.replace("; wv)", ")").replace("Version/4.0 ", "");
        // web.whatsapp.com and similar only serve desktop browsers.
        return desktop ? ua.replaceFirst("\\([^)]*\\)", "(X11; Linux x86_64)").replace(" Mobile ", " ") : ua;
    }

    private void openOutside(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            toast("لا يوجد تطبيق لفتح الرابط");
        }
    }

    private static String site(String host) {
        if (host == null) return "";
        String[] p = host.split("\\.");
        return p.length < 2 ? host : p[p.length - 2] + "." + p[p.length - 1];
    }

    private final class Chrome extends WebChromeClient {
        @Override public boolean onCreateWindow(WebView v, boolean dialog, boolean gesture, Message msg) {
            // Catch the new window's address: same site stays in this copy, others go to the browser.
            WebView probe = new WebView(ShellActivity.this);
            probe.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView p, WebResourceRequest r) {
                    Uri u = r.getUrl();
                    if (URLUtil.isNetworkUrl(u.toString())) {
                        String here = web.getUrl() == null ? null : Uri.parse(web.getUrl()).getHost();
                        if (site(u.getHost()).equals(site(here))) web.loadUrl(u.toString());
                        else openOutside(u);
                    }
                    p.post(p::destroy);
                    return true;
                }
            });
            ((WebView.WebViewTransport) msg.obj).setWebView(probe);
            msg.sendToTarget();
            return true;
        }

        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
            if (fileCallback != null) fileCallback.onReceiveValue(null);
            fileCallback = cb;
            Intent i = params.createIntent();
            // createIntent() ignores multi-select and keeps only the first accepted type.
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
            List<String> types = new ArrayList<>();
            for (String t : params.getAcceptTypes()) if (t.contains("/")) types.add(t);
            i.setType("*/*");
            if (!types.isEmpty() && types.size() == params.getAcceptTypes().length) {
                i.putExtra(Intent.EXTRA_MIME_TYPES, types.toArray(new String[0]));
            }
            try {
                startActivityForResult(i, REQ_FILE);
            } catch (ActivityNotFoundException e) {
                fileCallback = null;
                return false;
            }
            return true;
        }

        @Override public void onPermissionRequest(PermissionRequest r) {
            List<String> names = new ArrayList<>();
            for (String res : r.getResources()) {
                if (res.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) names.add("الكاميرا");
                if (res.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) names.add("الميكروفون");
            }
            if (names.isEmpty() || permRequest != null) { r.deny(); return; }
            permRequest = r;
            new AlertDialog.Builder(ShellActivity.this)
                    .setMessage("السماح لـ " + r.getOrigin().getHost() + " باستخدام " + String.join(" و", names) + "؟")
                    .setPositiveButton("سماح", (d, w) -> grantOrAsk())
                    .setNegativeButton("رفض", (d, w) -> finishPermission(false))
                    .setCancelable(false).show();
        }

        @Override public void onPermissionRequestCanceled(PermissionRequest r) {
            if (r == permRequest) permRequest = null;
        }
    }

    private void grantOrAsk() {
        if (permRequest == null) return;
        List<String> missing = new ArrayList<>();
        for (String p : androidPermissions()) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) missing.add(p);
        }
        if (missing.isEmpty()) finishPermission(true);
        else requestPermissions(missing.toArray(new String[0]), REQ_PERM);
    }

    private List<String> androidPermissions() {
        List<String> out = new ArrayList<>();
        for (String res : permRequest.getResources()) {
            if (res.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) out.add(Manifest.permission.CAMERA);
            if (res.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) out.add(Manifest.permission.RECORD_AUDIO);
        }
        return out;
    }

    private void finishPermission(boolean allow) {
        PermissionRequest r = permRequest;
        permRequest = null;
        if (r == null) return;
        if (!allow) { r.deny(); return; }
        List<String> grant = new ArrayList<>();
        for (String res : r.getResources()) {
            if (res.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                    || res.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE)) grant.add(res);
        }
        r.grant(grant.toArray(new String[0]));
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        boolean ok = results.length > 0;
        for (int r : results) ok &= r == PackageManager.PERMISSION_GRANTED;
        finishPermission(ok);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code != REQ_FILE || fileCallback == null) return;
        Uri[] uris = null;
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                uris = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < uris.length; i++) uris[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) {
                uris = new Uri[]{data.getData()};
            }
        }
        fileCallback.onReceiveValue(uris);
        fileCallback = null;
    }

    // ---- downloads ----

    private void download(String url, String ua, String disposition, String mime) {
        if (url.startsWith("blob:")) {
            // Blobs exist only inside the page: read there and hand the bytes over.
            web.evaluateJavascript("fetch(" + JSONObject.quote(url) + ").then(r=>r.blob()).then(b=>{"
                    + "const f=new FileReader();f.onload=()=>cloneDownloads.postMessage(f.result);"
                    + "f.readAsDataURL(b)}).catch(e=>cloneDownloads.postMessage(''))", null);
            return;
        }
        if (url.startsWith("data:")) { saveBlob(url); return; }
        if (!URLUtil.isNetworkUrl(url)) return;
        String name = URLUtil.guessFileName(url, disposition, mime);
        CookieManager cookies = CookieManager.getInstance();
        DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url))
                .addRequestHeader("User-Agent", ua)
                .setMimeType(mime)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
        String cookie = cookies.getCookie(url);
        if (cookie != null) r.addRequestHeader("Cookie", cookie);
        getSystemService(DownloadManager.class).enqueue(r);
        toast("جارٍ التنزيل: " + name);
    }

    private void saveBlob(String dataUrl) {
        int comma = dataUrl == null ? -1 : dataUrl.indexOf(',');
        if (comma < 0) { toast("تعذر تنزيل الملف"); return; }
        String head = dataUrl.substring(5, comma);
        String mime = head.split(";")[0];
        new Thread(() -> {
            String msg = "تم الحفظ في التنزيلات";
            try {
                byte[] bytes = head.endsWith("base64") ? Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
                        : Uri.decode(dataUrl.substring(comma + 1)).getBytes("UTF-8");
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, "clone-" + System.currentTimeMillis());
                v.put(MediaStore.Downloads.MIME_TYPE, mime.isEmpty() ? "application/octet-stream" : mime);
                Uri out = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                try (OutputStream os = getContentResolver().openOutputStream(out)) { os.write(bytes); }
            } catch (Exception e) {
                msg = "تعذر حفظ الملف: " + e.getMessage();
            }
            String m = msg;
            runOnUiThread(() -> toast(m));
        }).start();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---- lifecycle ----

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override protected void onPause() {
        super.onPause();
        if (web != null) CookieManager.getInstance().flush();
    }

    /** Android 12 and older; newer versions use the callback registered in onCreate. */
    @Override public void onBackPressed() { goBack(); }

    private void goBack() {
        if (web != null && web.canGoBack()) web.goBack();
        else moveTaskToBack(true); // keep the session alive
    }

    @Override protected void onDestroy() {
        if (web != null) {
            web.setVisibility(View.GONE);
            ((FrameLayout) web.getParent()).removeView(web);
            web.destroy();
        }
        super.onDestroy();
    }
}
