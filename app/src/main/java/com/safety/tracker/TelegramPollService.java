package com.safety.tracker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class TelegramPollService extends Service {

    private static final String CHANNEL_ID = "telegram_poll_channel";
    private static final String PREFS_NAME = "safety_prefs";
    private static final String KEY_LAST_UPDATE_ID = "last_update_id";
    public static final String KEY_PENDING_REQUEST = "pending_location_request";
    private static final long POLL_INTERVAL_MS = 10000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            executor.execute(() -> {
                pollUpdates();
                boolean pending = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                        .getBoolean(KEY_PENDING_REQUEST, false);
                if (pending) {
                    handler.post(() -> ServiceStarter.startLocationSender(TelegramPollService.this));
                }
            });
            handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(201, buildNotification());
        ServiceStarter.scheduleWatchdog(this);
        handler.removeCallbacks(pollRunnable);
        handler.post(pollRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        ServiceStarter.startPollService(this);
        ServiceStarter.scheduleWatchdog(this);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(pollRunnable);
        executor.shutdownNow();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Command Listener",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Safety Listener")
                .setContentText("Waiting for command")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .build();
    }

    private void setPendingRequest(boolean pending) {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit().putBoolean(KEY_PENDING_REQUEST, pending).apply();
    }

    private void pollUpdates() {
        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            long lastUpdateId = prefs.getLong(KEY_LAST_UPDATE_ID, 0L);
            long offset = lastUpdateId > 0 ? lastUpdateId + 1 : 0L;
            String urlStr = "https://api.telegram.org/bot" + Config.BOT_TOKEN
                    + "/getUpdates?timeout=5" + (offset > 0 ? "&offset=" + offset : "");

            String response = httpGet(urlStr);
            if (response == null) return;

            JSONObject root = new JSONObject(response);
            if (!root.optBoolean("ok", false)) return;

            JSONArray result = root.optJSONArray("result");
            if (result == null) return;

            long maxId = lastUpdateId;
            boolean triggered = false;

            for (int i = 0; i < result.length(); i++) {
                JSONObject update = result.getJSONObject(i);
                long updateId = update.optLong("update_id", 0L);
                if (updateId > maxId) maxId = updateId;

                if (update.has("message")) {
                    JSONObject msg = update.getJSONObject("message");
                    JSONObject chat = msg.optJSONObject("chat");
                    String chatId = chat != null ? String.valueOf(chat.optLong("id")) : "";
                    String text = msg.optString("text", "").trim().toLowerCase();

                    if (Config.ALLOWED_CHAT_ID.equals(chatId)) {
                        if ("/loc".equals(text) || "/location".equals(text)
                                || "loc".equals(text) || "location".equals(text)
                                || "/start".equals(text)) {
                            triggered = true;
                        }
                    }
                } else if (update.has("callback_query")) {
                    JSONObject cb = update.getJSONObject("callback_query");
                    String cbId = cb.optString("id", "");
                    String data = cb.optString("data", "");
                    JSONObject msg = cb.optJSONObject("message");
                    JSONObject chat = msg != null ? msg.optJSONObject("chat") : null;
                    String chatId = chat != null ? String.valueOf(chat.optLong("id")) : "";

                    if (Config.ALLOWED_CHAT_ID.equals(chatId) && "send_loc".equals(data)) {
                        triggered = true;
                        answerCallbackQuery(cbId, "Starting location check...");
                    }
                }
            }

            if (maxId > lastUpdateId) {
                prefs.edit().putLong(KEY_LAST_UPDATE_ID, maxId).apply();
            }
            if (triggered) {
                setPendingRequest(true);
            }
        } catch (Exception ignored) {
        }
    }

    private void answerCallbackQuery(String callbackQueryId, String text) {
        try {
            String urlStr = "https://api.telegram.org/bot" + Config.BOT_TOKEN + "/answerCallbackQuery";
            String body = "callback_query_id=" + URLEncoder.encode(callbackQueryId, "UTF-8")
                    + "&text=" + URLEncoder.encode(text, "UTF-8");
            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
            conn.disconnect();
        } catch (Exception ignored) {
        }
    }

    private String httpGet(String urlStr) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);

            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return null;

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
