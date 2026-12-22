package com.asl.ajuerp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.DownloadManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.webkit.JavascriptInterface;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * AJU ERP Android app: a WebView shell around the web ERP. Everything the user sees comes from
 * the server, so web changes reach the app at once; only this class, the icon, the name or
 * the start URL (res/values/strings.xml) need a new APK.
 */
public class MainActivity extends AppCompatActivity {

    private static final long EXIT_WINDOW_MS = 2000;
    private static final String ALERT_CHANNEL = "alerts";
    private static final long[] BUZZ = { 0, 250, 120, 250 };

    private WebView webView;
    private SwipeRefreshLayout swipe;
    private ProgressBar progress;
    private View errorView;

    private String startUrl;
    private String failedUrl;
    private long lastBackPress;

    /** For the page's alerts: in front only a buzz, behind other apps a notification. */
    private volatile boolean inFront;
    /** The page's server; only our own server may raise notifications. */
    private volatile String pageHost;
    private int alertId = 1;

    private ValueCallback<Uri[]> filePathCallback;
    private Uri cameraPhotoUri;
    private ActivityResultLauncher<Intent> fileChooser;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        startUrl = getString(R.string.start_url);
        webView = findViewById(R.id.webview);
        swipe = findViewById(R.id.swipe);
        progress = findViewById(R.id.progress);
        errorView = findViewById(R.id.error_view);

        fileChooser = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (filePathCallback == null) return;
            Uri[] uris = null;
            if (result.getResultCode() == RESULT_OK) {
                Intent data = result.getData();
                if (data != null && data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    uris = new Uri[n];
                    for (int i = 0; i < n; i++) uris[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data != null && data.getData() != null) {
                    uris = new Uri[] { data.getData() };
                } else if (cameraPhotoUri != null) {
                    uris = new Uri[] { cameraPhotoUri };   // camera writes to our file, returns no data
                }
            }
            filePathCallback.onReceiveValue(uris);
            filePathCallback = null;
            cameraPhotoUri = null;
        });

        setUpWebView();
        setUpAlerts();
        setUpSwipe();
        setUpBackButton();
        findViewById(R.id.retry).setOnClickListener(v -> retry());

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(startUrl);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setUpWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setAllowFileAccess(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        // native app feel: no pinch / zoom buttons
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setUserAgentString(s.getUserAgentString() + " " + getString(R.string.user_agent_suffix));

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
                if (scheme.equals("http") || scheme.equals("https")) return false;  // stay in the app
                // tel:, mailto:, whatsapp:, intent: ... go to the phone's own apps
                try {
                    Intent i = scheme.equals("intent")
                            ? Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                            : new Intent(Intent.ACTION_VIEW, uri);
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    i.setComponent(null);
                    startActivity(i);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, uri.toString(), Toast.LENGTH_SHORT).show();
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                pageHost = Uri.parse(url).getHost();
                progress.setVisibility(View.VISIBLE);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progress.setVisibility(View.GONE);
                swipe.setRefreshing(false);
                CookieManager.getInstance().flush();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showError(request.getUrl().toString());
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int p) {
                progress.setProgress(p);
                if (p >= 100) progress.setVisibility(View.GONE);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = callback;
                return openFileChooser(params);
            }
        });

        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) ->
                download(url, userAgent, contentDisposition, mimeType));
    }

    // ------------------------------------------------------------------ pull to refresh

    private void setUpSwipe() {
        swipe.setColorSchemeResources(R.color.brand);
        swipe.setOnRefreshListener(() -> {
            if (errorView.getVisibility() == View.VISIBLE) retry();
            else webView.reload();
        });
        // only at the top of the page, so scrolling a long list up does not reload it
        webView.getViewTreeObserver().addOnScrollChangedListener(() -> swipe.setEnabled(webView.getScrollY() == 0));
    }

    // ------------------------------------------------------------------ back button guard

    private void setUpBackButton() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                onBackPressedGuarded();
            }
        });
    }

    /**
     * Back goes back through the ERP pages, but never back to the Login screen: on Home (or the
     * bare page right after login), or when the previous page is Login, a second back within
     * 2 seconds closes the app.
     */
    private void onBackPressedGuarded() {
        if (errorView.getVisibility() == View.VISIBLE && webView.canGoBack()) {
            hideError();
            webView.goBack();
            return;
        }
        String current = webView.getUrl();
        String previous = previousUrl();
        boolean stop = !webView.canGoBack() || isHome(current) || isLogin(current) || isLogin(previous);
        if (!stop) {
            webView.goBack();
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastBackPress < EXIT_WINDOW_MS) {
            finish();
        } else {
            lastBackPress = now;
            Toast.makeText(this, getString(R.string.exit_hint, getString(R.string.app_name)), Toast.LENGTH_SHORT).show();
        }
    }

    private String previousUrl() {
        WebBackForwardList list = webView.copyBackForwardList();
        int i = list.getCurrentIndex();
        return i > 0 ? list.getItemAtIndex(i - 1).getUrl() : null;
    }

    /** ERP Home / dashboard: the context root ("/aju-erp/" or "/aju-erp") without a query, or the business chooser. */
    private boolean isHome(String url) {
        if (url == null) return true;
        Uri u = Uri.parse(url);
        String path = trimSlash(u.getPath());
        String root = trimSlash(Uri.parse(startUrl).getPath());
        boolean noQuery = TextUtils.isEmpty(u.getQuery());
        return noQuery && (path.equals(root) || path.isEmpty() || path.equals(root + "/business"));
    }

    private boolean isLogin(String url) {
        if (url == null) return false;
        String path = Uri.parse(url).getPath();
        if (path == null) return false;
        path = path.toLowerCase(Locale.ROOT);
        return path.endsWith("/login") || path.contains("/login/") || path.endsWith("/logout");
    }

    private static String trimSlash(String p) {
        if (p == null) return "";
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    // ------------------------------------------------------------------ error screen

    private void showError(String url) {
        failedUrl = url;
        errorView.setVisibility(View.VISIBLE);
        progress.setVisibility(View.GONE);
        swipe.setRefreshing(false);
    }

    private void hideError() {
        errorView.setVisibility(View.GONE);
    }

    private void retry() {
        hideError();
        String url = failedUrl != null ? failedUrl : startUrl;
        failedUrl = null;
        webView.loadUrl(url);
    }

    // ------------------------------------------------------------------ file upload

    private boolean openFileChooser(WebChromeClient.FileChooserParams params) {
        Intent picker;
        try {
            picker = params.createIntent();
        } catch (Exception e) {
            picker = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        }
        if (params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }

        List<Intent> extra = new ArrayList<>();
        if (acceptsImages(params)) {
            Intent camera = cameraIntent();
            if (camera != null) extra.add(camera);
        }

        Intent chooser = Intent.createChooser(picker, getString(R.string.choose_file));
        if (!extra.isEmpty()) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extra.toArray(new Intent[0]));
        try {
            fileChooser.launch(chooser);
            return true;
        } catch (ActivityNotFoundException e) {
            filePathCallback = null;
            return false;
        }
    }

    private static boolean acceptsImages(WebChromeClient.FileChooserParams params) {
        String[] types = params.getAcceptTypes();
        if (types == null || types.length == 0) return true;
        for (String t : types) {
            if (t == null || t.isEmpty() || t.startsWith("image") || t.equals("*/*")) return true;
        }
        return false;
    }

    private Intent cameraIntent() {
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (i.resolveActivity(getPackageManager()) == null) return null;
        try {
            File dir = new File(getCacheDir(), "camera");
            if (!dir.exists() && !dir.mkdirs()) return null;
            File photo = File.createTempFile("photo_", ".jpg", dir);
            cameraPhotoUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", photo);
            i.putExtra(MediaStore.EXTRA_OUTPUT, cameraPhotoUri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return i;
        } catch (Exception e) {
            cameraPhotoUri = null;
            return null;
        }
    }

    // ------------------------------------------------------------------ downloads

    private void download(String url, String userAgent, String contentDisposition, String mimeType) {
        try {
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show();
                return;
            }
            String name = URLUtil.guessFileName(url, contentDisposition, mimeType);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            r.setMimeType(mimeType);
            // the ERP session cookie, so reports behind the login download too
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) r.addRequestHeader("Cookie", cookie);
            r.addRequestHeader("User-Agent", userAgent);
            r.setTitle(name);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(r);
            Toast.makeText(this, getString(R.string.download_started, name), Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, R.string.download_failed, Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        inFront = true;
        webView.onResume();
    }

    @Override
    protected void onPause() {
        inFront = false;
        CookieManager.getInstance().flush();   // keep the login after the app is closed
        // webView.onPause() is left out on purpose: the restaurant screens keep checking for
        // new tickets and ready food behind other apps, so the phone can still notify.
        super.onPause();
    }

    // ------------------------------------------------------------------ alerts

    private void setUpAlerts() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(ALERT_CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription(getString(R.string.channel_desc));
            ch.enableVibration(true);
            ch.setVibrationPattern(BUZZ);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, 41);
        }
        webView.addJavascriptInterface(new AlertBridge(), "AJUERPAndroid");
    }

    private boolean ourServer() {
        String start = Uri.parse(startUrl).getHost();
        return start != null && start.equalsIgnoreCase(pageHost);
    }

    private void buzz() {
        Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null || !v.hasVibrator()) return;
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(BUZZ, -1));
        else v.vibrate(BUZZ, -1);
    }

    @SuppressLint("MissingPermission")   // checked just before notify()
    private void showAlert(String title, String text) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            buzz();
            return;
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent tap = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, ALERT_CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(ContextCompat.getColor(this, R.color.brand))
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setVibrate(BUZZ)
                .setAutoCancel(true)
                .setContentIntent(tap);
        NotificationManagerCompat.from(this).notify(alertId++, b.build());
    }

    /** window.AJUERPAndroid in the page: Restaurant Pro calls notify() for a new ticket, ready food or a table call. */
    public final class AlertBridge {
        @JavascriptInterface
        public void notify(String title, String text) {
            if (!ourServer()) return;
            String t = TextUtils.isEmpty(title) ? getString(R.string.app_name) : (title.length() > 80 ? title.substring(0, 80) : title);
            String b = text == null ? "" : (text.length() > 400 ? text.substring(0, 400) : text);
            runOnUiThread(() -> {
                if (inFront) buzz();
                else showAlert(t, b);
            });
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.stopLoading();
            webView.destroy();
        }
        super.onDestroy();
    }
}
