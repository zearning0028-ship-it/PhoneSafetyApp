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
import android.os.SystemClock;
import android.text.TextUtils;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TelegramPollService extends Service {

    private static final String CHANNEL_ID = "telegram_poll_channel";
    private static final String PREFS_NAME = "safety_prefs";
    private static final String KEY_LAST_UPDATE_ID = "last_update_id";
    public static final String KEY_PENDING_REQUEST = "pending_location_request";
    public static final String KEY_PENDING_PHOTO_REQUEST = "pending_photo_request";
    public static final String KEY_PENDING_PHOTO_MODE = "pending_photo_mode";
    public static final String KEY_PENDING_PHOTO_START = "pending_photo_start";
    public static final String KEY_PENDING_VIDEO_REQUEST = "pending_video_request";
    public static final String KEY_PENDING_VIDEO_MODE = "pending_video_mode";
    public static final String KEY_PENDING_VIDEO_START = "pending_video_start";
    public static final String KEY_SENT_DONE = "location_sent_done";
    private static final long POLL_INTERVAL_MS = 10000L;
    private static final long MAX_WINDOW_DURATION_MS = 3 * 60 * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private String deviceName;
    private String deviceId;
    private String batchCode;
    private long startedAtElapsed;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            boolean sentDone = prefs.getBoolean(KEY_SENT_DONE, false);
            long elapsed = SystemClock.elapsedRealtime() - startedAtElapsed;

            if (sentDone || elapsed >= MAX_WINDOW_DURATION_MS) {
                ServiceStarter.scheduleNextHourlyWindow(TelegramPollService.this);
                stopSelf();
                return;
            }

            executor.execute(() -> {
                pollUpdates();
                SharedPreferences current = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                boolean pendingLoc = current.getBoolean(KEY_PENDING_REQUEST, false);
                boolean pendingPhoto = current.getBoolean(KEY_PENDING_PHOTO_REQUEST, false);
                boolean pendingVideo = current.getBoolean(KEY_PENDING_VIDEO_REQUEST, false);

                if (pendingLoc) {
                    handler.post(() -> ServiceStarter.startLocationSender(TelegramPollService.this));
                } else if (pendingPhoto) {
                    String pMode = current.getString(KEY_PENDING_PHOTO_MODE, "latest");
                    int pStart = current.getInt(KEY_PENDING_PHOTO_START, -1);
                    handler.post(() -> ServiceStarter.startPhotoSender(TelegramPollService.this, pMode, pStart));
                } else if (pendingVideo) {
                    String vMode = current.getString(KEY_PENDING_VIDEO_MODE, "latest");
                    int vStart = current.getInt(KEY_PENDING_VIDEO_START, -1);
                    handler.post(() -> ServiceStarter.startVideoSender(TelegramPollService.this, vMode, vStart));
                }
            });

            handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        deviceName = DeviceInfo.getOrSaveDeviceName(this);
        deviceId = DeviceInfo.getOrSaveDeviceId(this);
        batchCode = DeviceInfo.getOrSaveBatchCode(this);
        startedAtElapsed = SystemClock.elapsedRealtime();

        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SENT_DONE, false)
                .apply();

        createChannel();
        startForeground(201, buildNotification());
        ServiceStarter.scheduleNextHourlyWindow(this);

        executor.execute(() -> {
            registerBotCommands();
            sendDeviceActionButtons(
                    "Active [" + deviceName + " | " + batchCode + "]\n"
                            + "Shortcut: " + (TextUtils.isEmpty(DeviceInfo.getShortcutKeyword(this)) ? "none" : DeviceInfo.getShortcutKeyword(this))
            );
        });

        handler.removeCallbacks(pollRunnable);
        handler.post(pollRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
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
                .setContentTitle("Safety Window")
                .setContentText(deviceName + " (" + batchCode + ")")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .build();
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
            List<String> incomingMessages = new ArrayList<>();

            for (int i = 0; i < result.length(); i++) {
                JSONObject update = result.getJSONObject(i);
                long updateId = update.optLong("update_id", 0L);
                if (updateId > maxId) maxId = updateId;

                if (update.has("message")) {
                    JSONObject msg = update.getJSONObject("message");
                    JSONObject chat = msg.optJSONObject("chat");
                    String chatId = chat != null ? String.valueOf(chat.optLong("id")) : "";
                    String rawText = msg.optString("text", "").trim();

                    if (Config.ALLOWED_CHAT_ID.equals(chatId) && !TextUtils.isEmpty(rawText)) {
                        incomingMessages.add(rawText);
                    }
                } else if (update.has("callback_query")) {
                    JSONObject cb = update.getJSONObject("callback_query");
                    String cbId = cb.optString("id", "");
                    String data = cb.optString("data", "");
                    JSONObject msg = cb.optJSONObject("message");
                    JSONObject chat = msg != null ? msg.optJSONObject("chat") : null;
                    String chatId = chat != null ? String.valueOf(chat.optLong("id")) : "";

                    if (Config.ALLOWED_CHAT_ID.equals(chatId) && !TextUtils.isEmpty(data)) {
                        handleCallbackData(prefs, cbId, data);
                    }
                }
            }

            // Pass 1: /start, /devices, /shortcut
            for (String rawText : incomingMessages) {
                String lower = rawText.toLowerCase(Locale.ROOT).trim();
                String[] parts = lower.split("\\s+");
                if (parts.length == 0) continue;
                String cmd = parts[0];

                if ("/start".equals(cmd) || "/devices".equals(cmd)) {
                    sendDeviceActionButtons("Device: " + deviceName + " | Batch: " + batchCode);
                } else if ("/shortcut".equals(cmd) && parts.length >= 3) {
                    String targetBatch = parts[1].trim();
                    String keyword = parts[2].trim();
                    if (batchCode.equalsIgnoreCase(targetBatch) || deviceId.equalsIgnoreCase(targetBatch)) {
                        DeviceInfo.saveShortcutKeyword(this, keyword);
                        sendPlainMessage("[" + deviceName + " | " + batchCode + "] Shortcut saved: '" + keyword + "'");
                    }
                }
            }

            // Pass 2: /loc, /pho, /vid
            for (String rawText : incomingMessages) {
                String lower = rawText.toLowerCase(Locale.ROOT).trim();
                String[] parts = lower.split("\\s+");
                if (parts.length == 0) continue;
                String cmd = parts[0];

                if ("/loc".equals(cmd) && parts.length >= 2) {
                    String target = parts[1].trim();
                    if (DeviceInfo.matchesTarget(this, target)) {
                        prefs.edit().putBoolean(KEY_PENDING_REQUEST, true).apply();
                        sendPlainMessage("[" + deviceName + " | " + batchCode + "] Location request queued.");
                    }
                } else if (("/pho".equals(cmd) || "/vid".equals(cmd)) && parts.length >= 3) {
                    String modeToken = parts[1].trim();
                    String target = parts[2].trim();
                    if (DeviceInfo.matchesTarget(this, target)) {
                        ParsedMode parsed = parseModeToken(modeToken);
                        if (parsed != null) {
                            if ("/pho".equals(cmd)) {
                                prefs.edit()
                                        .putBoolean(KEY_PENDING_PHOTO_REQUEST, true)
                                        .putString(KEY_PENDING_PHOTO_MODE, parsed.mode)
                                        .putInt(KEY_PENDING_PHOTO_START, parsed.startIndex)
                                        .apply();
                                sendPlainMessage("[" + deviceName + " | " + batchCode + "] Photo request (" + modeToken + ") queued.");
                            } else {
                                prefs.edit()
                                        .putBoolean(KEY_PENDING_VIDEO_REQUEST, true)
                                        .putString(KEY_PENDING_VIDEO_MODE, parsed.mode)
                                        .putInt(KEY_PENDING_VIDEO_START, parsed.startIndex)
                                        .apply();
                                sendPlainMessage("[" + deviceName + " | " + batchCode + "] Video request (" + modeToken + ") queued.");
                            }
                        }
                    }
                }
            }

            if (maxId > lastUpdateId) {
                prefs.edit().putLong(KEY_LAST_UPDATE_ID, maxId).apply();
            }
        } catch (Exception ignored) {
        }
    }

    private static class ParsedMode {
        final String mode;
        final int startIndex;

        ParsedMode(String mode, int startIndex) {
            this.mode = mode;
            this.startIndex = startIndex;
        }
    }

    // Supports: "latest", "next", "next15", "15"
    private ParsedMode parseModeToken(String token) {
        if ("latest".equals(token)) {
            return new ParsedMode("latest", 0);
        }
        if ("next".equals(token)) {
            return new ParsedMode("next", -1);
        }
        Matcher nextNum = Pattern.compile("^next(\\d+)$").matcher(token);
        if (nextNum.matches()) {
            int idx = Integer.parseInt(nextNum.group(1));
            return new ParsedMode("custom", Math.max(0, idx));
        }
        Matcher plainNum = Pattern.compile("^(\\d+)$").matcher(token);
        if (plainNum.matches()) {
            int idx = Integer.parseInt(plainNum.group(1));
            return new ParsedMode("custom", Math.max(0, idx));
        }
        return null;
    }

    private void handleCallbackData(SharedPreferences prefs, String cbId, String data) {
        if (data.startsWith("loc:")) {
            String targetId = data.substring(4);
            if (deviceId.equals(targetId)) {
                prefs.edit().putBoolean(KEY_PENDING_REQUEST, true).apply();
                answerCallbackQuery(cbId, "Queued location for " + deviceName);
            }
        } else if (data.startsWith("pho:")) {
            String targetId = data.substring(4);
            if (deviceId.equals(targetId)) {
                prefs.edit()
                        .putBoolean(KEY_PENDING_PHOTO_REQUEST, true)
                        .putString(KEY_PENDING_PHOTO_MODE, "latest")
                        .putInt(KEY_PENDING_PHOTO_START, 0)
                        .apply();
                answerCallbackQuery(cbId, "Queued photos for " + deviceName);
            }
        } else if (data.startsWith("vid:")) {
            String targetId = data.substring(4);
            if (deviceId.equals(targetId)) {
                prefs.edit()
                        .putBoolean(KEY_PENDING_VIDEO_REQUEST, true)
                        .putString(KEY_PENDING_VIDEO_MODE, "latest")
                        .putInt(KEY_PENDING_VIDEO_START, 0)
                        .apply();
                answerCallbackQuery(cbId, "Queued videos for " + deviceName);
            }
        }
    }

    private void registerBotCommands() {
        HttpURLConnection conn = null;
        try {
            String urlStr = "https://api.telegram.org/bot" + Config.BOT_TOKEN + "/setMyCommands";
            JSONArray cmds = new JSONArray();
            cmds.put(makeCmd("start", "Show device & batch info"));
            cmds.put(makeCmd("devices", "Show device action buttons"));
            cmds.put(makeCmd("shortcut", "Set shortcut: /shortcut B-1234 my"));
            cmds.put(makeCmd("loc", "Location: /loc my"));
            cmds.put(makeCmd("pho", "Photos: /pho latest|next|next15 my"));
            cmds.put(makeCmd("vid", "Videos: /vid latest|next|next15 my"));

            JSONObject payload = new JSONObject();
            payload.put("commands", cmds);

            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private JSONObject makeCmd(String command, String description) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("command", command);
        obj.put("description", description);
        return obj;
    }

    private void sendDeviceActionButtons(String text) {
        HttpURLConnection conn = null;
        try {
            String urlStr = "https://api.telegram.org/bot" + Config.BOT_TOKEN + "/sendMessage";
            JSONObject payload = new JSONObject();
            payload.put("chat_id", Config.ALLOWED_CHAT_ID);
            payload.put("text", text);

            JSONArray row1 = new JSONArray();
            JSONObject locBtn = new JSONObject();
            locBtn.put("text", "📍 " + deviceName + " (" + batchCode + ")");
            locBtn.put("callback_data", "loc:" + deviceId);
            row1.put(locBtn);

            JSONArray row2 = new JSONArray();
            JSONObject phoBtn = new JSONObject();
            phoBtn.put("text", "🖼 Photos (" + batchCode + ")");
            phoBtn.put("callback_data", "pho:" + deviceId);
            row2.put(phoBtn);

            JSONObject vidBtn = new JSONObject();
            vidBtn.put("text", "🎬 Videos (" + batchCode + ")");
            vidBtn.put("callback_data", "vid:" + deviceId);
            row2.put(vidBtn);

            JSONArray keyboardRows = new JSONArray();
            keyboardRows.put(row1);
            keyboardRows.put(row2);

            JSONObject replyMarkup = new JSONObject();
            replyMarkup.put("inline_keyboard", keyboardRows);
            payload.put("reply_markup", replyMarkup);

            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void sendPlainMessage(String text) {
        HttpURLConnection conn = null;
        try {
            String urlStr = "https://api.telegram.org/bot" + Config.BOT_TOKEN + "/sendMessage";
            String body = "chat_id=" + URLEncoder.encode(Config.ALLOWED_CHAT_ID, "UTF-8")
                    + "&text=" + URLEncoder.encode(text, "UTF-8");
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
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
