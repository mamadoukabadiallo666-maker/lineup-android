package com.lineup.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.util.Map;

/**
 * Recoit les notifications push envoyees par LineUp (Firebase Cloud Messaging)
 * et les affiche dans le centre de notifications Android, meme quand
 * l'application est fermee.
 */
public class LineUpMessagingService extends FirebaseMessagingService {
    private static final String CHANNEL_ALERTS = "lineup_alerts_v2";

    @Override
    public void onMessageReceived(@NonNull RemoteMessage message) {
        super.onMessageReceived(message);
        String title = "LineUp";
        String body = "";
        String url = "";
        if (message.getNotification() != null) {
            if (message.getNotification().getTitle() != null) title = message.getNotification().getTitle();
            if (message.getNotification().getBody() != null) body = message.getNotification().getBody();
        }
        Map<String, String> data = message.getData();
        if (data != null) {
            if (data.get("title") != null && !data.get("title").isEmpty()) title = data.get("title");
            if (data.get("body") != null && !data.get("body").isEmpty()) body = data.get("body");
            if (data.get("url") != null) url = data.get("url");
        }
        if (body == null) body = "";
        showNotification(title, body, url);
    }

    @Override
    public void onNewToken(@NonNull String token) {
        super.onNewToken(token);
        try {
            getSharedPreferences("lineup_push", Context.MODE_PRIVATE).edit().putString("fcm_token", token).apply();
        } catch (Exception ignored) {}
    }

    private void showNotification(String title, String body, String url) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            Uri sound = Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.lineup_notification);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ALERTS, "Alertes LineUp", NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription("Messages, demandes d'amis, r\u00e9actions et commentaires");
                channel.enableVibration(true);
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                channel.setSound(sound, attrs);
                nm.createNotificationChannel(channel);
            }
            Intent intent = new Intent(this, MainActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(this, 0, intent, flags);

            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder = new Notification.Builder(this, CHANNEL_ALERTS);
            } else {
                builder = new Notification.Builder(this);
                builder.setPriority(Notification.PRIORITY_HIGH);
                builder.setSound(sound);
            }
            Notification notification = builder
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(title == null || title.isEmpty() ? "LineUp" : title)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            int id = 2000 + (int) (System.currentTimeMillis() % 100000);
            nm.notify(id, notification);
        } catch (Exception ignored) {}
    }
}
