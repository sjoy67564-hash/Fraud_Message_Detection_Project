package com.example.fraudsmsdetection;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import androidx.core.app.NotificationCompat;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public class NotificationMonitorService extends NotificationListenerService {

    private static final String API_URL =
            "https://sjoy67564-hash--sms-spam-classifier-api-spamclassifier-predict.us-east.modal.run";
    private static final String CHANNEL_ID = "fraud_sms_channel";
    private static String lastText = "";
    private static long lastTime = 0;

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        NotificationManager manager = getNotifManager();
        if (manager != null) {
            manager.notify(99999, new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("🛡️ All-App Fraud Scanner চালু হয়েছে")
                    .setContentText("শুধুমাত্র ইনকামিং মেসেজ পর্যবেক্ষণ করা হচ্ছে")
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setAutoCancel(true).build());
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (sbn == null) return;
            String pkg = sbn.getPackageName();

            if (!isAllowedMessagingApp(pkg)) return;
            if (sbn.isOngoing()) return;

            Notification notification = sbn.getNotification();
            if (notification == null || notification.extras == null) return;
            if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

            if (notification.category != null && !Notification.CATEGORY_MESSAGE.equals(notification.category)) {
                return;
            }

            SharedPreferences prefs = getSharedPreferences("FraudSmsPrefs", MODE_PRIVATE);
            if (!prefs.getBoolean("auto_scan_enabled", true)) return;

            Bundle extras = notification.extras;
            Object titleObj = extras.get(Notification.EXTRA_TITLE);
            String title = (titleObj != null) ? titleObj.toString().trim() : "";

            if (title.isEmpty() || title.equalsIgnoreCase("Messenger") ||
                    title.equalsIgnoreCase("WhatsApp") || title.equalsIgnoreCase("You") ||
                    title.equals("আপনি")) {
                return;
            }

            String message = extractIncomingMessage(extras);
            if (message.isEmpty() || message.length() < 3) return;

            String lowerMsg = message.toLowerCase(Locale.ROOT);
            String lowerTitle = title.toLowerCase(Locale.ROOT);
            if (lowerMsg.contains("chat is active") ||
                    lowerMsg.contains("chat heads active") ||
                    lowerMsg.contains("checking for new messages") ||
                    lowerMsg.contains("new messages") ||
                    lowerMsg.contains("whatsapp web") ||
                    lowerMsg.contains("tap to view") ||
                    lowerMsg.contains("active now") ||
                    lowerTitle.contains("chat is active") ||
                    lowerTitle.contains("chat heads") ||
                    lowerMsg.startsWith("you:") ||
                    message.startsWith("আপনি:")) {
                return;
            }

            long now = System.currentTimeMillis();
            if (message.equals(lastText) && (now - lastTime) < 5000) return;
            lastText = message;
            lastTime = now;

            String appName = getAppName(pkg);
            String senderInfo = appName + " • " + title;
            final int notifId = (int) (now % 100000);

            showScanningAlert(notifId, senderInfo);

            new Thread(() -> {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(API_URL);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    conn.setConnectTimeout(45000);
                    conn.setReadTimeout(45000);
                    conn.setDoOutput(true);

                    JSONObject req = new JSONObject();
                    req.put("message", message);
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(req.toString().getBytes(StandardCharsets.UTF_8));
                    }

                    InputStream is = (conn.getResponseCode() >= 200 && conn.getResponseCode() < 300)
                            ? conn.getInputStream() : conn.getErrorStream();
                    BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    br.close();

                    JSONObject res = new JSONObject(sb.toString());
                    String label = res.optString("label", "UNKNOWN").trim();
                    double conf = res.optDouble("confidence", 0.0);
                    if (conf <= 1.0) conf *= 100;

                    SmsReceiver.saveToHistory(getApplicationContext(), senderInfo, message, label, conf);
                    showFinalAlert(notifId, senderInfo, label, conf, message);

                } catch (Exception e) {
                    showErrorAlert(notifId, senderInfo, message);
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }).start();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    private boolean isAllowedMessagingApp(String pkg) {
        return pkg.contains("whatsapp") ||
                pkg.contains("orca") ||
                pkg.contains("facebook.katana") ||
                pkg.contains("instagram") ||
                pkg.contains("telegram") ||
                pkg.contains("imo") ||
                pkg.contains("twitter");
    }

    private String extractIncomingMessage(Bundle extras) {
        Parcelable[] messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null && messages.length > 0) {
            Parcelable last = messages[messages.length - 1];
            if (last instanceof Bundle) {
                Bundle msgBundle = (Bundle) last;
                Object senderObj = msgBundle.get("sender");
                if (senderObj != null) {
                    String s = senderObj.toString().trim();
                    if (s.equalsIgnoreCase("You") || s.equals("আপনি")) return "";
                }
                Object textObj = msgBundle.get("text");
                if (textObj != null) return textObj.toString().trim();
            }
        }
        Object bigTextObj = extras.get(Notification.EXTRA_BIG_TEXT);
        if (bigTextObj != null) return bigTextObj.toString().trim();

        Object textObj = extras.get(Notification.EXTRA_TEXT);
        if (textObj != null) return textObj.toString().trim();

        return "";
    }

    private String getAppName(String pkg) {
        if (pkg.contains("whatsapp")) return "WhatsApp";
        if (pkg.contains("orca") || pkg.contains("facebook")) return "Messenger";
        if (pkg.contains("instagram")) return "Instagram";
        if (pkg.contains("telegram")) return "Telegram";
        if (pkg.contains("imo")) return "imo";
        if (pkg.contains("twitter")) return "X";
        return "Message";
    }

    private NotificationManager getNotifManager() {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "Fraud Alerts", NotificationManager.IMPORTANCE_HIGH));
        }
        return manager;
    }

    private void showScanningAlert(int notifId, String sender) {
        NotificationManager manager = getNotifManager();
        if (manager == null) return;
        manager.notify(notifId, new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("🔍 " + sender + " স্ক্যান হচ্ছে...")
                .setContentText("AI মেসেজটি যাচাই করছে...")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOngoing(true).build());
    }

    private void showFinalAlert(int notifId, String sender, String label, double conf, String message) {
        NotificationManager manager = getNotifManager();
        if (manager == null) return;

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.putExtra("open_tab", "history");
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, notifId, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String norm = label.toUpperCase(Locale.ROOT);
        String cStr = String.format(Locale.US, "%.2f", conf);
        String title = (norm.contains("SPAM") || norm.contains("FRAUD"))
                ? "⚠️ সতর্কতা: SPAM / প্রতারণামূলক মেসেজ! (" + cStr + "%)"
                : (norm.contains("PROMO") ? "📢 প্রমোশনাল (PROMO) মেসেজ (" + cStr + "%)" : "✅ নিরাপদ (HAM) মেসেজ (" + cStr + "%)");

        manager.notify(notifId, new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(sender + ": " + message)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(sender + "\n" + message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pi)
                .setOngoing(false)
                .setAutoCancel(true).build());
    }

    private void showErrorAlert(int notifId, String sender, String message) {
        NotificationManager manager = getNotifManager();
        if (manager == null) return;
        manager.notify(notifId, new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("⚠️ " + sender + " স্ক্যান ব্যর্থ হয়েছে")
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOngoing(false)
                .setAutoCancel(true).build());
    }
}
