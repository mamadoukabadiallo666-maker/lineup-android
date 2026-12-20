package com.lineup.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Met à jour l'application LineUp toute seule : vérifie la version publiée sur
 * GitHub, télécharge le nouvel APK et ouvre l'installation Android.
 */
public class UpdateManager {
    private static final String VERSION_URL = "https://raw.githubusercontent.com/mamadoukabadiallo666-maker/lineup-android/main/release/version.json";
    private static final long CHECK_INTERVAL = 6L * 60L * 60L * 1000L;
    private final Activity activity;
    private boolean dialogShowing = false;
    private boolean pendingInstall = false;
    private File downloadedApk;

    public UpdateManager(Activity activity) {
        this.activity = activity;
    }

    public void check(final boolean force) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    SharedPreferences prefs = activity.getSharedPreferences("lineup_update", Context.MODE_PRIVATE);
                    long now = System.currentTimeMillis();
                    if (!force && now - prefs.getLong("last_check", 0L) < CHECK_INTERVAL) return;
                    conn = (HttpURLConnection) new URL(VERSION_URL + "?t=" + now).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(10000);
                    conn.setRequestProperty("Cache-Control", "no-cache");
                    if (conn.getResponseCode() != 200) return;
                    BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                    reader.close();
                    JSONObject obj = new JSONObject(sb.toString());
                    final int latest = obj.optInt("versionCode", 0);
                    final String apkUrl = obj.optString("apkUrl", "");
                    final String notes = obj.optString("notes", "");
                    PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
                    int current = Build.VERSION.SDK_INT >= 28 ? (int) info.getLongVersionCode() : info.versionCode;
                    prefs.edit().putLong("last_check", now).apply();
                    if (latest > current && !apkUrl.isEmpty()) {
                        activity.runOnUiThread(new Runnable() {
                            @Override public void run() { showUpdateDialog(apkUrl, notes); }
                        });
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }).start();
    }

    public void onResume() {
        if (pendingInstall && downloadedApk != null && downloadedApk.exists()) {
            if (Build.VERSION.SDK_INT < 26 || activity.getPackageManager().canRequestPackageInstalls()) {
                pendingInstall = false;
                installApk(downloadedApk);
            }
        }
    }

    private void showUpdateDialog(final String apkUrl, String notes) {
        if (dialogShowing || activity.isFinishing()) return;
        dialogShowing = true;
        String message = "Une nouvelle version de LineUp est prête.";
        if (notes != null && !notes.trim().isEmpty()) message += "\n\n" + notes;
        new AlertDialog.Builder(activity)
            .setTitle("Mise à jour disponible")
            .setMessage(message)
            .setPositiveButton("Mettre à jour", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    dialog.dismiss();
                    dialogShowing = false;
                    startUpdateDownload(apkUrl);
                }
            })
            .setNegativeButton("Plus tard", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface dialog, int which) {
                    dialog.dismiss();
                    dialogShowing = false;
                }
            })
            .setOnCancelListener(new DialogInterface.OnCancelListener() {
                @Override public void onCancel(DialogInterface dialog) { dialogShowing = false; }
            })
            .show();
    }

    private void startUpdateDownload(final String apkUrl) {
        Toast.makeText(activity, "Téléchargement de la mise à jour...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    File dir = new File(activity.getFilesDir(), "updates");
                    if (!dir.exists()) dir.mkdirs();
                    final File out = new File(dir, "lineup-update.apk");
                    if (out.exists()) out.delete();
                    conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                    conn.setInstanceFollowRedirects(true);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(30000);
                    conn.setRequestProperty("Cache-Control", "no-cache");
                    if (conn.getResponseCode() != 200) throw new Exception("HTTP " + conn.getResponseCode());
                    InputStream in = conn.getInputStream();
                    FileOutputStream fos = new FileOutputStream(out);
                    byte[] buffer = new byte[8192];
                    int n;
                    while ((n = in.read(buffer)) > 0) fos.write(buffer, 0, n);
                    fos.flush();
                    fos.close();
                    in.close();
                    if (out.length() < 10000) throw new Exception("APK incomplet");
                    downloadedApk = out;
                    activity.runOnUiThread(new Runnable() {
                        @Override public void run() { askInstallPermissionOrInstall(out); }
                    });
                } catch (Exception e) {
                    activity.runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(activity, "Mise à jour impossible. Réessaie plus tard.", Toast.LENGTH_LONG).show();
                        }
                    });
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }).start();
    }

    private void askInstallPermissionOrInstall(final File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            pendingInstall = true;
            new AlertDialog.Builder(activity)
                .setTitle("Autoriser la mise à jour")
                .setMessage("Autorise LineUp à installer des applications, puis reviens dans LineUp pour terminer la mise à jour.")
                .setPositiveButton("Ouvrir les réglages", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        try {
                            activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.getPackageName())));
                        } catch (Exception ignored) {}
                    }
                })
                .setNegativeButton("Plus tard", null)
                .show();
            return;
        }
        installApk(apk);
    }

    private void installApk(File apk) {
        try {
            Uri apkUri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", apk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "Installation impossible : " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
