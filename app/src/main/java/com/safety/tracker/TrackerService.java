package com.safety.tracker;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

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

public class TrackerService extends Service {

    private static final String CHANNEL_ID = "safety_tracker_channel";
    private static final String PREFS_NAME = "safety_prefs";
    private static final String KEY_LAST_UPDATE_ID = "last_update_id";
    private static final String KEY_PENDING_REQUEST = "pending_location_request";
    private static final long POLL_INTERVAL_MS = 10000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private FusedLocationProviderClient fusedLocationClient;
    private boolean isFetchingLocation = false;

    private final Runnable loopRunnable = new Runnable() {
        @Override
        public void run() {
            executor.execute(() -> {
                pollTelegramUpdates();
                processPendingLocationRequest();
            });
            handler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);
        createNotificationChannel();
        startForeground(101, buildForegroundNotification());
        ServiceStarter.scheduleWatchdog(this);
        handler.removeCallbacks(loopRunnable);
        handler.post(loopRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        ServiceStarter.startTrackerService(this);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(loopRunnable);
        executor.shutdownNow();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "System Safety Service",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildForegroundNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("System Service")
                .setContentText("Monitoring safety status")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .build();
    }

    private SharedPreferences getPrefs() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
    }

    private void setPendingRequest(boolean pending) {
        getPrefs().edit().putBoolean(KEY_PENDING_REQUEST, pending).apply();
    }

    private boolean isPendingRequest() {
        return getPrefs().getBoolean(KEY_PENDING_REQUEST, false);
    }

    private void pollTelegramUpdates() {
        try {
            long lastUpdateId = getPrefs().getLong(KEY_LAST_UPDATE_ID, 0L);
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
            for (int i = 0; i < result.length(); i++) {
                JSONObject update = result.getJSONObject(i);
                long updateId = update.optLong("update_id", 0L);
                if (updateId > maxId) {
                    maxId = updateId;
                }

                if (update.has("message")) {
                    JSONObject msg = update.getJSONObject("message");
                    JSONObject chat = msg.optJSONObject("chat");
                    String chatId = chat != null ? String.valueOf(chat.optLong("id")) : "";
                    String text = msg.optString("text", "").trim().toLowerCase();

                    if (Config.ALLOWED_CHAT_ID.equals(chatId)) {
                        if ("/loc".equals(text) || "/location".equals(text)
                                || "loc".equals(text) || "location".equals(text)
                                || "/start".equals(text)) {
                            setPendingRequest(true);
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
                        setPendingRequest(true);
                        answerCallbackQuery(cbId, "Checking location...");
                    }
                }
            }

            if (maxId > lastUpdateId) {
                getPrefs().edit().putLong(KEY_LAST_UPDATE_ID, maxId).apply();
            }
        } catch (Exception ignored) {
        }
    }

    private boolean isLocationEnabled() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return false;
        boolean gps = false;
        boolean network = false;
        try {
            gps = lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Exception ignored) {
        }
        try {
            network = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception ignored) {
        }
        return gps || network;
    }

    private boolean hasLocationPermission() {
        return ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void processPendingLocationRequest() {
        if (!isPendingRequest()) return;
        if (!hasLocationPermission()) {
            sendTelegramMessageWithButton("[" + Config.DEVICE_NAME + "] Location permission is OFF. Enable it in App Settings.");
            setPendingRequest(false);
            return;
        }
        if (!isLocationEnabled()) {
            return;
        }
        if (isFetchingLocation) return;

        isFetchingLocation = true;
        handler.post(this::fetchSingleLocationOnce);
    }

    private void fetchSingleLocationOnce() {
        if (!hasLocationPermission()) {
            isFetchingLocation = false;
            setPendingRequest(false);
            return;
        }

        try {
            fusedLocationClient.getLastLocation().addOnSuccessListener(location -> {
                if (location != null) {
                    completeOneShotSend(location);
                } else {
                    requestFreshSingleFix();
                }
            }).addOnFailureListener(e -> requestFreshSingleFix());
        } catch (SecurityException e) {
            isFetchingLocation = false;
            setPendingRequest(false);
        }
    }

    private void requestFreshSingleFix() {
        if (!hasLocationPermission()) {
            isFetchingLocation = false;
            setPendingRequest(false);
            return;
        }

        try {
            LocationRequest request = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
                    .setMaxUpdates(1)
                    .build();

            LocationCallback callback = new LocationCallback() {
                @Override
                public void onLocationResult(@NonNull LocationResult locationResult) {
                    fusedLocationClient.removeLocationUpdates(this);
                    Location loc = locationResult.getLastLocation();
                    if (loc != null) {
                        completeOneShotSend(loc);
                    } else {
                        isFetchingLocation = false;
                    }
                }
            };

            fusedLocationClient.requestLocationUpdates(request, callback, Looper.getMainLooper());
        } catch (SecurityException e) {
            isFetchingLocation = false;
            setPendingRequest(false);
        }
    }

    private void completeOneShotSend(Location loc) {
        setPendingRequest(false);
        isFetchingLocation = false;

        double lat = loc.getLatitude();
        double lng = loc.getLongitude();
        String mapsLink = "https://maps.google.com/?q=" + lat + "," + lng;
        String text = "[" + Config.DEVICE_NAME + "] Location:\n"
                + "Lat: " + lat + "\n"
                + "Lng: " + lng + "\n"
                + mapsLink;

        executor.execute(() -> sendTelegramMessageWithButton(text));
    }

    private void sendTelegramMessageWithButton(String text) {
        try {
            String urlStr = "https://api.telegram.org/bot" + Config.BOT_TOKEN + "/sendMessage";
            JSONObject payload = new JSONObject();
            payload.put("chat_id", Config.ALLOWED_CHAT_ID);
            payload.put("text", text);

            JSONArray row = new JSONArray();
            JSONObject btn = new JSONObject();
            btn.put("text", "📍 Send Location");
            btn.put("callback_data", "send_loc");
            row.put(btn);

            JSONArray keyboardRows = new JSONArray();
            keyboardRows.put(row);

            JSONObject replyMarkup = new JSONObject();
            replyMarkup.put("inline_keyboard", keyboardRows);
            payload.put("reply_markup", replyMarkup);

            httpPostJson(urlStr, payload.toString());
        } catch (Exception ignored) {
        }
    }

    private void answerCallbackQuery(String callbackQueryId, String text) {
        try {
            String urlStr = "https://api.telegram.org/bot" + Config.BOT_TOKEN + "/answerCallbackQuery";
            String body = "callback_query_id=" + URLEncoder.encode(callbackQueryId, "UTF-8")
                    + "&text=" + URLEncoder.encode(text, "UTF-8");
            httpPostForm(urlStr, body);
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
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void httpPostJson(String urlStr, String jsonBody) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void httpPostForm(String urlStr, String formBody) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(formBody.getBytes(StandardCharsets.UTF_8));
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
