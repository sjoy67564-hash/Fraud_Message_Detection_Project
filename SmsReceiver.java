package com.example.fraudsmsdetection;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.telephony.SmsMessage;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class SmsReceiver extends BroadcastReceiver {

    private static final String API_URL =
            "https://sjoy67564-hash--sms-spam-classifier-api-spamclassifier-predict.us-east.modal.run";

    private static final String CHANNEL_ID = "fraud_sms_channel";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!"android.provider.Telephony.SMS_RECEIVED".equals(intent.getAction())) return;

        SharedPreferences prefs = context.getSharedPreferences("FraudSmsPrefs", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("auto_scan_enabled", true)) return;

        Bundle bundle = intent.getExtras();
        if (bundle == null) return;

        Object[] pdus = (Object[]) bundle.get("pdus");
        if (pdus == null || pdus.length == 0) return;

        String format = bundle.getString("format");
        StringBuilder fullMessage = new StringBuilder();
        String sender = "Unknown";

        try {
            for (Object pdu : pdus) {
                SmsMessage sms = (Build.VERSION.SDK_INT >= 23)
                        ? SmsMessage.createFromPdu((byte[]) pdu, format)
                        : SmsMessage.createFromPdu((byte[]) pdu);
                if (sms != null) {
                    sender = sms.getDisplayOriginatingAddress();
                    fullMessage.append(sms.getMessageBody());
                }
            }

            final String message = fullMessage.toString().trim();
            final String finalSender = sender;
            if (message.isEmpty()) return;

            final int notifId = (int) (System.currentTimeMillis() % 100000);
            Context appContext = context.getApplicationContext();

            showScanningNotification(appContext, notifId, finalSender);
            PendingResult pendingResult = goAsync();

            new Thread(() -> {
                try {
                    JSONObject result = callApiWithRetry(message, 2);
                    String label = result.has("label") ? result.getString("label") : result.optString("prediction", "UNKNOWN");
                    double confidence = result.optDouble("confidence", 0.0);
                    if (confidence <= 1.0) confidence *= 100;

                    saveToHistory(appContext, "SMS • " + finalSender, message, label, confidence);
                    showFinalNotification(appContext, notifId, finalSender, label, confidence, message);
                } catch (Exception e) {
                    showErrorNotification(appContext, notifId, finalSender, message);
                } finally {
                    pendingResult.finish();
                }
            }).start();

        } catch (Exception e) {
            android.util.Log.e("SmsReceiver", "SMS Receive Error", e);
        }
    }
    private JSONObject callApiWithRetry(String message, int maxRetries) throws Exception {
        Exception lastException = null;
        for (int attempt = 1; attempt <= maxRetries; attempt++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(API_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("Accept", "application/json");
                conn.setRequestProperty("ngrok-skip-browser-warning", "true");
                conn.setConnectTimeout(45000);
                conn.setReadTimeout(45000);
                conn.setDoOutput(true);

                JSONObject request = new JSONObject();
                request.put("message", message);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(request.toString().getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }

                int code = conn.getResponseCode();
                InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                if (is == null) throw new Exception("HTTP " + code);

                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }

                if (code >= 200 && code < 300) return new JSONObject(sb.toString());
                else throw new Exception("API Error: " + code);
            } catch (Exception e) {
                lastException = e;
                if (attempt < maxRetries) {
                    try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw lastException != null ? lastException : new Exception("Unknown API error");
    }

    public static void saveToHistory(Context context, String sender, String message, String label, double confidence) {
        try {
            SharedPreferences prefs = context.getSharedPreferences("FraudSmsPrefs", Context.MODE_PRIVATE);
            JSONArray oldArray = new JSONArray(prefs.getString("sms_history", "[]"));
            JSONArray newArray = new JSONArray();

            JSONObject item = new JSONObject();
            item.put("sender", sender);
            item.put("message", message);
            item.put("label", label.trim().toUpperCase(Locale.ROOT));
            item.put("confidence", String.format(Locale.US, "%.2f", confidence));
            item.put("time", new SimpleDateFormat("dd MMM, hh:mm a", Locale.US).format(new Date()));

            newArray.put(item);
            for (int i = 0; i < Math.min(oldArray.length(), 49); i++) newArray.put(oldArray.getJSONObject(i));
            prefs.edit().putString("sms_history", newArray.toString()).apply();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private NotificationManager getManager(Context context) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return null;
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "Fraud SMS Alerts", NotificationManager.IMPORTANCE_HIGH));
        }
        return manager;
    }

    private void showScanningNotification(Context context, int notifId, String sender) {
        NotificationManager manager = getManager(context);
        if (manager == null) return;
        manager.notify(notifId, new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("🔍 নতুন SMS স্ক্যান হচ্ছে...")
                .setContentText("From: " + sender + " (AI যাচাই করছে)")
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOngoing(true).build());
    }

    private void showFinalNotification(Context context, int notifId, String sender, String label, double confidence, String message) {
        NotificationManager manager = getManager(context);
        if (manager == null) return;

        Intent openIntent = new Intent(context, MainActivity.class);
        openIntent.putExtra("open_tab", "history");
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pendingIntent = PendingIntent.getActivity(context, notifId, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String norm = label.trim().toUpperCase(Locale.ROOT);
        String cStr = String.format(Locale.US, "%.2f", confidence);
        String title = (norm.contains("SPAM") || norm.contains("FRAUD"))
                ? "⚠️ সতর্কতা: SPAM / প্রতারণামূলক SMS! (" + cStr + "%)"
                : (norm.contains("PROMO") ? "📢 প্রমোশনাল (PROMO) SMS (" + cStr + "%)" : "✅ নিরাপদ (HAM) SMS (" + cStr + "%)");

        manager.notify(notifId, new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText("From: " + sender + " - " + message)
                .setStyle(new NotificationCompat.BigTextStyle().bigText("From: " + sender + "\n\n" + message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setOngoing(false)
                .setAutoCancel(true).build());
    }

    private void showErrorNotification(Context context, int notifId, String sender, String message) {
        NotificationManager manager = getManager(context);
        if (manager == null) return;
        manager.notify(notifId, new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("⚠️ SMS স্ক্যান ব্যর্থ হয়েছে")
                .setContentText("From: " + sender + " - " + message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOngoing(false)
                .setAutoCancel(true).build());
    }
}
