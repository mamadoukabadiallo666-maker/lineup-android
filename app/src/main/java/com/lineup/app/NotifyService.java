package com.lineup.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.webkit.CookieManager;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Verifie en arriere-plan les nouvelles notifications LineUp et affiche une
 * notification Android (messages, demandes d'ami, reactions, commentaires).
 */
public class NotifyService extends Service {
    private static final String BASE = "https://lineup-66lo.onrender.com";
    private static final String POLL_URL = BASE + "/notifications/sondage/";
    private static final String CHANNEL_SERVICE = "lineup_service";
    private static final String CHANNEL_ALERTS = "lineup_alerts_v2";
    private static final String OLD_ALERTS_CHANNEL = "lineup_alerts";
    private static final int ONGOING_ID = 1;
    private static final int ALERT_ID = 1001;

    private static volatile boolean appVisible = false;
    private volatile boolean running = false;
    private Thread worker;

    public static void setAppVisible(boolean visible) {
        appVisible = visible;
    }

    private Uri alertSoundUri() {
        return Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.lineup_notification);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels();
        startForeground(ONGOING_ID, buildOngoing());
    }

    private Notification buildOngoing() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(this, CHANNEL_SERVICE);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setContentTitle("LineUp")
                .setContentText("Notifications activees")
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @SuppressWarnings("deprecation")
    private void createChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            NotificationChannel serviceChannel = new NotificationChannel(
                    CHANNEL_SERVICE, "LineUp en arriere-plan", NotificationManager.IMPORTANCE_LOW);
            serviceChannel.setDescription("Permet de recevoir les alertes LineUp");
            nm.createNotificationChannel(serviceChannel);

            NotificationChannel alerts = new NotificationChannel(
                    CHANNEL_ALERTS, "Alertes LineUp", NotificationManager.IMPORTANCE_HIGH);
            alerts.setDescription("Messages, demandes d'ami, reactions et commentaires");
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            alerts.setSound(alertSoundUri(), attrs);
            alerts.enableVibration(true);
            alerts.setVibrationPattern(new long[]{0, 220, 120, 180});
            nm.createNotificationChannel(alerts);
            nm.deleteNotificationChannel(OLD_ALERTS_CHANNEL);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!running) {
            running = true;
            worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    while (running) {
                        try {
                            checkOnce();
                        } catch (Exception ignored) {
                        }
                        for (int i = 0; i < 30 && running; i++) {
                            SystemClock.sleep(1000);
                        }
                    }
                }
            });
            worker.start();
        }
        return START_STICKY;
    }

    private String readAll(InputStream input) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        reader.close();
        return sb.toString();
    }

    private void checkOnce() throws Exception {
        String cookie = CookieManager.getInstance().getCookie(BASE);
        if (cookie == null || cookie.trim().isEmpty()) {
            return;
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(POLL_URL).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(20000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Cookie", cookie);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("X-Requested-With", "XMLHttpRequest");
        conn.setRequestProperty("User-Agent", "LineUpAndroid/1.1");
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                return;
            }
            String body = readAll(conn.getInputStream());
            JSONObject obj = new JSONObject(body);
            if (!obj.optBoolean("authenticated", false)) {
                return;
            }
            int unread = obj.optInt("unread", 0);
            String latest = obj.optString("latest", "");

            SharedPreferences prefs = getSharedPreferences("lineup_notify", MODE_PRIVATE);
            int last = prefs.getInt("last_unread", -1);
            if (last < 0) {
                prefs.edit().putInt("last_unread", unread).apply();
                return;
            }
            if (unread > last && !appVisible) {
                showAlert(unread, latest);
            }
            if (unread != last) {
                prefs.edit().putInt("last_unread", unread).apply();
            }
        } finally {
            conn.disconnect();
        }
    }

    @SuppressWarnings("deprecation")
    private void showAlert(int unread, String latest) {
        String text = latest != null ? latest.trim() : "";
        if (text.isEmpty()) {
            text = unread > 1
                    ? ("Tu as " + unread + " nouvelles notifications.")
                    : "Tu as une nouvelle notification.";
        }
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(this, CHANNEL_ALERTS);
        } else {
            builder = new Notification.Builder(this);
            builder.setSound(alertSoundUri());
            builder.setVibrate(new long[]{0, 220, 120, 180});
            builder.setPriority(Notification.PRIORITY_HIGH);
        }
        Notification notification = builder
                .setContentTitle("LineUp")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(ALERT_ID, notification);
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
