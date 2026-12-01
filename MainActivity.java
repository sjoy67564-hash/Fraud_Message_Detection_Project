package com.example.fraudsmsdetection;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final String API_URL =
            "https://sjoy67564-hash--sms-spam-classifier-api-spamclassifier-predict.us-east.modal.run";

    private EditText etSmsInput;
    private Button btnCheckSms;
    private TextView tvResult, tvHeaderTitle;
    private ScrollView pageHome;
    private LinearLayout pageHistory, pageSettings, pageAbout, historyContainer, drawerOverlay;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            setContentView(R.layout.activity_main);
            initViews();
            requestAppPermissions();
            setupNavigation();
            setupSettings();

            btnCheckSms.setOnClickListener(v -> {
                String smsText = etSmsInput.getText().toString().trim();
                if (smsText.isEmpty()) {
                    tvResult.setText("দয়া করে একটি SMS লিখুন!");
                    tvResult.setTextColor(Color.parseColor("#FF5252"));
                    return;
                }
                checkSmsWithBertApi(smsText);
            });

            if (getIntent() != null && "history".equals(getIntent().getStringExtra("open_tab"))) {
                switchPage("history");
            }
        } catch (Exception e) {
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void initViews() {
        etSmsInput = findViewById(R.id.etSmsInput);
        btnCheckSms = findViewById(R.id.btnCheckSms);
        tvResult = findViewById(R.id.tvResult);
        tvHeaderTitle = findViewById(R.id.tvHeaderTitle);
        pageHome = findViewById(R.id.pageHome);
        pageHistory = findViewById(R.id.pageHistory);
        pageSettings = findViewById(R.id.pageSettings);
        pageAbout = findViewById(R.id.pageAbout);
        historyContainer = findViewById(R.id.historyContainer);
        drawerOverlay = findViewById(R.id.drawerOverlay);
    }

    private void setupNavigation() {
        findViewById(R.id.btnOpenDrawer).setOnClickListener(v -> drawerOverlay.setVisibility(View.VISIBLE));
        findViewById(R.id.drawerOutsideArea).setOnClickListener(v -> drawerOverlay.setVisibility(View.GONE));
        findViewById(R.id.menuHome).setOnClickListener(v -> { drawerOverlay.setVisibility(View.GONE); switchPage("home"); });
        findViewById(R.id.menuHistory).setOnClickListener(v -> { drawerOverlay.setVisibility(View.GONE); switchPage("history"); });
        findViewById(R.id.menuSettings).setOnClickListener(v -> { drawerOverlay.setVisibility(View.GONE); switchPage("settings"); });
        findViewById(R.id.menuAbout).setOnClickListener(v -> { drawerOverlay.setVisibility(View.GONE); switchPage("about"); });
    }

    private void switchPage(String page) {
        pageHome.setVisibility(View.GONE);
        pageHistory.setVisibility(View.GONE);
        pageSettings.setVisibility(View.GONE);
        pageAbout.setVisibility(View.GONE);

        if ("history".equals(page)) {
            pageHistory.setVisibility(View.VISIBLE);
            tvHeaderTitle.setText("SMS Scan History");
            loadHistoryList();
        } else if ("settings".equals(page)) {
            pageSettings.setVisibility(View.VISIBLE);
            tvHeaderTitle.setText("Settings");
        } else if ("about".equals(page)) {
            pageAbout.setVisibility(View.VISIBLE);
            tvHeaderTitle.setText("About App");
        } else {
            pageHome.setVisibility(View.VISIBLE);
            tvHeaderTitle.setText("Fraud SMS Guard AI");
        }
    }
    private void loadHistoryList() {
        historyContainer.removeAllViews();
        try {
            SharedPreferences prefs = getSharedPreferences("FraudSmsPrefs", MODE_PRIVATE);
            JSONArray array = new JSONArray(prefs.getString("sms_history", "[]"));
            if (array.length() == 0) {
                TextView emptyTv = new TextView(this);
                emptyTv.setText("এখনো কোনো মেসেজ পরীক্ষা করা হয়নি।");
                emptyTv.setTextColor(Color.parseColor("#94A3B8"));
                emptyTv.setPadding(20, 40, 20, 20);
                historyContainer.addView(emptyTv);
                return;
            }
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundColor(Color.parseColor("#1E293B"));
                card.setPadding(24, 20, 24, 20);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, 0, 16);
                card.setLayoutParams(lp);

                String label = item.optString("label", "HAM");
                String conf = item.optString("confidence", "0");
                String time = item.optString("time", "");

                TextView tvStatus = new TextView(this);
                tvStatus.setTypeface(null, android.graphics.Typeface.BOLD);
                if (label.contains("SPAM") || label.contains("FRAUD")) {
                    tvStatus.setText("⚠️ SPAM / FRAUD (" + conf + "%) • " + time);
                    tvStatus.setTextColor(Color.parseColor("#FF5252"));
                } else if (label.contains("PROMO")) {
                    tvStatus.setText("📢 PROMO (" + conf + "%) • " + time);
                    tvStatus.setTextColor(Color.parseColor("#FFB74D"));
                } else {
                    tvStatus.setText("✅ SAFE / HAM (" + conf + "%) • " + time);
                    tvStatus.setTextColor(Color.parseColor("#69F0AE"));
                }

                TextView tvBody = new TextView(this);
                tvBody.setText("From: " + item.optString("sender", "Manual") + "\n" + item.optString("message", ""));
                tvBody.setTextColor(Color.parseColor("#E2E8F0"));
                tvBody.setPadding(0, 8, 0, 0);

                card.addView(tvStatus);
                card.addView(tvBody);
                historyContainer.addView(card);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void setupSettings() {
        SharedPreferences prefs = getSharedPreferences("FraudSmsPrefs", MODE_PRIVATE);
        Switch sw = findViewById(R.id.switchAutoScan);
        sw.setChecked(prefs.getBoolean("auto_scan_enabled", true));
        sw.setOnCheckedChangeListener((b, isChecked) -> prefs.edit().putBoolean("auto_scan_enabled", isChecked).apply());

        findViewById(R.id.btnClearHistory).setOnClickListener(v -> {
            prefs.edit().putString("sms_history", "[]").apply();
            loadHistoryList();
            Toast.makeText(this, "হিস্ট্রি মুছে ফেলা হয়েছে", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btnAppPermissions).setOnClickListener(v -> {
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
        });
    }

    private void requestAppPermissions() {
        if (Build.VERSION.SDK_INT >= 23) {
            ArrayList<String> list = new ArrayList<>();
            if (checkSelfPermission(Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) list.add(Manifest.permission.RECEIVE_SMS);
            if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) list.add(Manifest.permission.READ_SMS);
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) list.add(Manifest.permission.POST_NOTIFICATIONS);
            String[] permArray = list.toArray(new String[list.size()]);
            if (permArray.length > 0) requestPermissions(permArray, 101);
        }
    }

    private void checkSmsWithBertApi(String message) {
        btnCheckSms.setEnabled(false);
        tvResult.setText("BERT AI দিয়ে পরীক্ষা করা হচ্ছে...");
        tvResult.setTextColor(Color.LTGRAY);

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(API_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setRequestProperty("ngrok-skip-browser-warning", "true");
                conn.setConnectTimeout(60000);
                conn.setReadTimeout(60000);
                conn.setDoOutput(true);

                JSONObject req = new JSONObject();
                req.put("message", message);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(req.toString().getBytes(StandardCharsets.UTF_8));
                }

                InputStream is = (conn.getResponseCode() >= 200 && conn.getResponseCode() < 300) ? conn.getInputStream() : conn.getErrorStream();
                BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();

                JSONObject res = new JSONObject(sb.toString());
                String label = res.optString("label", "UNKNOWN").trim();
                double conf = res.optDouble("confidence", 0.0);
                if (conf <= 1.0) conf *= 100;

                SmsReceiver.saveToHistory(getApplicationContext(), "Manual Scan", message, label, conf);

                final double fConf = conf;
                final String fLabel = label.toUpperCase(Locale.ROOT);

                runOnUiThread(() -> {
                    btnCheckSms.setEnabled(true);
                    String cStr = String.format(Locale.US, "%.2f", fConf);
                    if (fLabel.equals("SPAM") || fLabel.equals("FRAUD")) {
                        tvResult.setText("⚠️ FRAUD / SPAM!\nConfidence: " + cStr + "%");
                        tvResult.setTextColor(Color.parseColor("#FF5252"));
                    } else if (fLabel.equals("PROMO")) {
                        tvResult.setText("📢 PROMO SMS\nConfidence: " + cStr + "%");
                        tvResult.setTextColor(Color.parseColor("#FFB74D"));
                    } else {
                        tvResult.setText("✅ SAFE (HAM) SMS\nConfidence: " + cStr + "%");
                        tvResult.setTextColor(Color.parseColor("#69F0AE"));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    btnCheckSms.setEnabled(true);
                    tvResult.setText("সংযোগ সমস্যা: " + e.getMessage());
                    tvResult.setTextColor(Color.parseColor("#FF5252"));
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }
}
