package com.lineup.app;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.URLUtil;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.google.firebase.messaging.FirebaseMessaging;

import java.io.File;

public class MainActivity extends Activity {
    private static final String START_URL = "https://lineup-66lo.onrender.com/";
    private static final int REQUEST_FILE = 7001;
    private static final int REQUEST_PERMS = 7002;
    private static final int REQUEST_NOTIF = 7003;
    private static final int REQUEST_CAMERA_PERM = 7004;
    private static final int REQUEST_GEO_PERM = 7005;
    private String pendingGeoOrigin;
    private GeolocationPermissions.Callback pendingGeoCallback;
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private Uri pendingCameraUri;
    private File pendingCameraFile;
    private boolean pendingMultiple;
    private static final String[] DOCUMENT_MIME_TYPES = new String[]{
        "application/pdf",
        "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
        "text/plain", "text/csv", "text/rtf", "application/rtf",
        "application/zip", "application/x-zip-compressed",
        "application/x-rar-compressed", "application/vnd.rar", "application/x-7z-compressed"
    };
    private boolean reloadScheduled = false;
    private UpdateManager updateManager;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(Color.parseColor("#0B5D3B"));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        webView = new WebView(this);
        root.addView(webView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        // Toujours demander les pages fraiches au serveur : aucun cache WebView.
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        webView.clearCache(true);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if (scheme != null && (scheme.equals("mailto") || scheme.equals("tel") || scheme.equals("sms") || scheme.equals("whatsapp"))) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, uri)); } catch (Exception ignored) {}
                    return true;
                }
                return false;
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse errorResponse) {
                if (request != null && request.isForMainFrame() && errorResponse != null && errorResponse.getStatusCode() >= 500) {
                    retrySoon(view);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (Build.VERSION.SDK_INT >= 23 && request != null && request.isForMainFrame()) {
                    retrySoon(view);
                }
            }
        });

        webView.addJavascriptInterface(new DownloadBridge(), "LineupAndroid");
        webView.addJavascriptInterface(new PushBridge(), "LineupPush");
        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
                String fileName = URLUtil.guessFileName(url, contentDisposition, mimetype);
                startDownload(url, fileName, mimetype, userAgent);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onGeolocationPermissionsShowPrompt(final String origin, final GeolocationPermissions.Callback callback) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                            pendingGeoOrigin = origin;
                            pendingGeoCallback = callback;
                            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST_GEO_PERM);
                        } else {
                            callback.invoke(origin, true, false);
                        }
                    }
                });
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override public void run() { request.grant(request.getResources()); }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView wv, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = callback;
                String accept = "";
                if (params != null && params.getAcceptTypes() != null) {
                    StringBuilder builder = new StringBuilder();
                    for (String part : params.getAcceptTypes()) {
                        if (part != null && !part.trim().isEmpty()) {
                            if (builder.length() > 0) builder.append(',');
                            builder.append(part.trim().toLowerCase());
                        }
                    }
                    accept = builder.toString();
                }
                boolean capture = params != null && params.isCaptureEnabled();
                pendingMultiple = params != null && params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE;
                boolean wantsImage = accept.contains("image/") || accept.contains(".jpg") || accept.contains(".jpeg") || accept.contains(".png") || accept.contains(".webp") || accept.contains(".heic") || accept.contains(".heif");
                boolean wantsVideo = accept.contains("video/");
                boolean wantsAudio = accept.contains("audio/");
                try {
                    if (capture && wantsImage) {
                        openCamera();
                    } else if (wantsImage) {
                        openGallery(false, pendingMultiple);
                    } else if (wantsVideo) {
                        openGallery(true, pendingMultiple);
                    } else if (wantsAudio) {
                        openAudioPicker();
                    } else if (!accept.isEmpty()) {
                        openDocumentPicker();
                    } else {
                        openGenericPicker();
                    }
                    return true;
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "Sélecteur indisponible", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });

        if (savedInstanceState == null) {
            webView.loadUrl(START_URL);
        } else {
            webView.restoreState(savedInstanceState);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, REQUEST_PERMS);
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIF);
            }
        }
        updateManager = new UpdateManager(this);
        updateManager.check(true);
        // Les alertes sont d\u00e9sormais pouss\u00e9es par Firebase (LineUpMessagingService).
    }

    @Override
    protected void onResume() {
        super.onResume();
        NotifyService.setAppVisible(true);
        if (updateManager != null) updateManager.onResume();
    }

    @Override
    protected void onPause() {
        NotifyService.setAppVisible(false);
        super.onPause();
    }

    private void retrySoon(final WebView view) {
        if (reloadScheduled) return;
        reloadScheduled = true;
        Toast.makeText(this, "LineUp se r\u00e9veille, nouvelle tentative dans quelques secondes...", Toast.LENGTH_LONG).show();
        view.postDelayed(new Runnable() {
            @Override public void run() {
                reloadScheduled = false;
                view.reload();
            }
        }, 8000);
    }

    private void startNotifyService() {
        try {
            Intent service = new Intent(this, NotifyService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(service);
            } else {
                startService(service);
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQUEST_FILE) {
            java.util.ArrayList<Uri> choisis = new java.util.ArrayList<>();
            if (resultCode == Activity.RESULT_OK) {
                if (pendingCameraUri != null && pendingCameraFile != null && pendingCameraFile.exists() && pendingCameraFile.length() > 0) {
                    choisis.add(pendingCameraUri);
                } else if (data != null && data.getClipData() != null && data.getClipData().getItemCount() > 0) {
                    ClipData clip = data.getClipData();
                    for (int index = 0; index < clip.getItemCount(); index++) {
                        Uri morceau = clip.getItemAt(index).getUri();
                        if (morceau != null) choisis.add(morceau);
                    }
                } else if (data != null && data.getData() != null) {
                    choisis.add(data.getData());
                }
            } else if (pendingCameraFile != null && pendingCameraFile.exists()) {
                pendingCameraFile.delete();
            }
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(choisis.isEmpty() ? null : choisis.toArray(new Uri[0]));
                filePathCallback = null;
            }
            pendingCameraUri = null;
            pendingCameraFile = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CAMERA_PERM) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                openCamera();
            } else {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                    filePathCallback = null;
                }
                Toast.makeText(this, "Autorisez l'appareil photo pour prendre une photo", Toast.LENGTH_LONG).show();
            }
        }
        if (requestCode == REQUEST_GEO_PERM) {
            String origin = pendingGeoOrigin;
            GeolocationPermissions.Callback cb = pendingGeoCallback;
            pendingGeoOrigin = null;
            pendingGeoCallback = null;
            if (cb != null && origin != null) {
                boolean ok = grantResults.length > 0;
                for (int g : grantResults) { if (g != PackageManager.PERMISSION_GRANTED) { ok = false; break; } }
                cb.invoke(origin, ok, false);
                if (!ok) {
                    Toast.makeText(this, "Autorisez la localisation pour partager votre position exacte", Toast.LENGTH_LONG).show();
                }
            }
        }
    }

    private void openGallery(boolean video, boolean multiple) {
        String mime = video ? "video/*" : "image/*";
        // Android 13 et plus : sélecteur de photos du système, avec plusieurs choix
        if (!video && Build.VERSION.SDK_INT >= 33) {
            try {
                Intent pick = new Intent("android.provider.action.PICK_IMAGES");
                pick.setType(mime);
                if (multiple) {
                    pick.putExtra("android.provider.extra.PICK_IMAGES_MAX", 7);
                }
                startActivityForResult(pick, REQUEST_FILE);
                return;
            } catch (Exception ignored) { }
        }
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime);
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(Intent.createChooser(intent, video ? "Choisir une vidéo" : "Choisir des photos"), REQUEST_FILE);
            return;
        } catch (Exception ignored) { }
        Intent fallback = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        fallback.addCategory(Intent.CATEGORY_OPENABLE);
        fallback.setType(mime);
        fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
        fallback.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivityForResult(fallback, REQUEST_FILE);
    }

    private void openDocumentPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, DOCUMENT_MIME_TYPES);
        try {
            startActivityForResult(intent, REQUEST_FILE);
        } catch (Exception e) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.addCategory(Intent.CATEGORY_OPENABLE);
            fallback.setType("*/*");
            fallback.putExtra(Intent.EXTRA_MIME_TYPES, DOCUMENT_MIME_TYPES);
            startActivityForResult(Intent.createChooser(fallback, "Choisir un document"), REQUEST_FILE);
        }
    }

    private void openAudioPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("audio/*");
        try {
            startActivityForResult(intent, REQUEST_FILE);
        } catch (Exception e) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.addCategory(Intent.CATEGORY_OPENABLE);
            fallback.setType("audio/*");
            startActivityForResult(Intent.createChooser(fallback, "Choisir un audio"), REQUEST_FILE);
        }
    }

    private void openGenericPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_FILE);
    }

    private void openCamera() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{ Manifest.permission.CAMERA }, REQUEST_CAMERA_PERM);
            return;
        }
        try {
            File dir = new File(getCacheDir(), "captures");
            if (!dir.exists()) dir.mkdirs();
            if (pendingCameraFile != null && pendingCameraFile.exists()) pendingCameraFile.delete();
            pendingCameraFile = File.createTempFile("lineup_", ".jpg", dir);
            pendingCameraUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", pendingCameraFile);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, pendingCameraUri);
            intent.setClipData(ClipData.newRawUri("photo", pendingCameraUri));
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, REQUEST_FILE);
        } catch (Exception e) {
            pendingCameraUri = null;
            pendingCameraFile = null;
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(null);
                filePathCallback = null;
            }
            Toast.makeText(this, "Appareil photo indisponible", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    private void startDownload(String url, String fileName, String mimetype, String userAgent) {
        try {
            if (url == null || url.isEmpty()) return;
            if (fileName == null || fileName.trim().isEmpty()) {
                fileName = URLUtil.guessFileName(url, null, mimetype);
            }
            fileName = fileName.replace("/", "_").replace("\\", "_");
            String lower = fileName.toLowerCase();
            String dir = Environment.DIRECTORY_DOWNLOADS;
            if ((mimetype != null && mimetype.startsWith("image/")) || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".gif") || lower.endsWith(".webp")) {
                dir = Environment.DIRECTORY_PICTURES;
            } else if ((mimetype != null && mimetype.startsWith("video/")) || lower.endsWith(".mp4") || lower.endsWith(".mov") || lower.endsWith(".mkv")) {
                dir = Environment.DIRECTORY_MOVIES;
            } else if ((mimetype != null && mimetype.startsWith("audio/")) || lower.endsWith(".mp3") || lower.endsWith(".ogg") || lower.endsWith(".wav") || lower.endsWith(".m4a") || lower.endsWith(".webm")) {
                dir = Environment.DIRECTORY_MUSIC;
            }
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            if (mimetype != null && !mimetype.isEmpty()) request.setMimeType(mimetype);
            if (userAgent != null) request.addRequestHeader("User-Agent", userAgent);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) request.addRequestHeader("Cookie", cookie);
            request.setTitle("LineUp · " + fileName);
            request.setDescription("Téléchargement LineUp");
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setAllowedOverMetered(true);
            request.setDestinationInExternalPublicDir(dir, "LineUp/" + fileName);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            dm.enqueue(request);
            Toast.makeText(MainActivity.this, "Enregistré dans la galerie : " + fileName, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(MainActivity.this, "Téléchargement impossible : " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private class DownloadBridge {
        @JavascriptInterface
        public void download(final String url, final String fileName, final String mimetype) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    String agent = webView.getSettings().getUserAgentString();
                    startDownload(url, fileName, mimetype, agent);
                }
            });
        }
    }

    private class PushBridge {
        @JavascriptInterface
        public void getToken() {
            try {
                FirebaseMessaging.getInstance().getToken().addOnCompleteListener(task -> {
                    if (!task.isSuccessful() || task.getResult() == null) return;
                    final String token = task.getResult();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (webView == null) return;
                            webView.evaluateJavascript("window.lineupPushToken && window.lineupPushToken('" + token + "')", null);
                        }
                    });
                });
            } catch (Exception ignored) {}
        }
    }

}
