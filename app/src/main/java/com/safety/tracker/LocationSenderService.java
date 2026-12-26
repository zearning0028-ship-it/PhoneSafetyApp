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
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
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

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LocationSenderService extends Service {

    private static final String CHANNEL_ID = "location_sender_channel";
    private static final String PREFS_NAME = "safety_prefs";
    private static final long CHECK_INTERVAL_MS = 6000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private FusedLocationProviderClient fusedLocationClient;
    private boolean isFetching = false;
    private boolean isSentAndDone = false;
    private String deviceName;
    private String deviceId;
    private String batchCode;

    private final Runnable checkRunnable = new Runnable() {
        @Override
        public void run() {
            if (isSentAndDone) {
                stopAllAndScheduleNextHour();
                return;
            }
            if (!hasLocationPermission()) {
                clearPendingAndStop("[" + deviceName + " | " + batchCode + "] Location permission is OFF.");
                return;
            }
            if (!isLocationEnabled()) {
                handler.postDelayed(this, CHECK_INTERVAL_MS);
                return;
            }
            if (!isFetching) {
                isFetching = true;
                fetchOnceAndStop();
            }
            handler.postDelayed(this, CHECK_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        deviceName = DeviceInfo.getOrSaveDeviceName(this);
        deviceId = DeviceInfo.getOrSaveDeviceId(this);
        batchCode = DeviceInfo.getOrSaveBatchCode(this);
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);
        createChannel();
        startForeground(202, buildNotification());
        handler.post(checkRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(checkRunnable);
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
                    "Location Fetch Task",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Location Task")
                .setContentText("Fetching " + deviceName + " (" + batchCode + ")")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .build();
    }

    private void markDoneAndClearPending() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit()
                .putBoolean(TelegramPollService.KEY_PENDING_REQUEST, false)
                .putBoolean(TelegramPollService.KEY_SENT_DONE, true)
                .apply();
    }

    private void stopAllAndScheduleNextHour() {
        ServiceStarter.scheduleNextTenMinuteWindow(this);
        ServiceStarter.stopPollService(this);
        stopSelf();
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

    private void clearPendingAndStop(String message) {
        if (isSentAndDone) return;
        isSentAndDone = true;
        markDoneAndClearPending();
        executor.execute(() -> {
            sendTelegramMessageWithButton(message);
            handler.post(this::stopAllAndScheduleNextHour);
        });
    }

    private Location getFallbackLastLocation() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        try {
            Location net = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            Location gps = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (gps != null && net != null) {
                return gps.getTime() >= net.getTime() ? gps : net;
            }
            return gps != null ? gps : net;
        } catch (SecurityException ignored) {
            return null;
        }
    }

    private void fetchOnceAndStop() {
        if (!hasLocationPermission()) {
            isFetching = false;
            clearPendingAndStop("[" + deviceName + " | " + batchCode + "] Location permission is OFF.");
            return;
        }

        try {
            fusedLocationClient.getLastLocation().addOnSuccessListener(loc -> {
                if (isSentAndDone) return;
                if (loc != null) {
                    sendLocationOnceAndStop(loc);
                } else {
                    Location fb = getFallbackLastLocation();
                    if (fb != null) {
                        sendLocationOnceAndStop(fb);
                    } else {
                        requestFreshFixOnce();
                    }
                }
            }).addOnFailureListener(e -> {
                if (isSentAndDone) return;
                Location fb = getFallbackLastLocation();
                if (fb != null) {
                    sendLocationOnceAndStop(fb);
                } else {
                    requestFreshFixOnce();
                }
            });
        } catch (SecurityException e) {
            isFetching = false;
            clearPendingAndStop("[" + deviceName + " | " + batchCode + "] Location permission denied.");
        }
    }

    private void requestFreshFixOnce() {
        if (!hasLocationPermission()) {
            isFetching = false;
            clearPendingAndStop("[" + deviceName + " | " + batchCode + "] Location permission denied.");
            return;
        }

        try {
            LocationRequest req = new LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 2000L)
                    .setMaxUpdates(1)
                    .build();

            LocationCallback cb = new LocationCallback() {
                @Override
                public void onLocationResult(@NonNull LocationResult result) {
                    fusedLocationClient.removeLocationUpdates(this);
                    isFetching = false;
                    Location loc = result.getLastLocation();
                    if (loc != null && !isSentAndDone) {
                        sendLocationOnceAndStop(loc);
                    }
                }
            };

            fusedLocationClient.requestLocationUpdates(req, cb, Looper.getMainLooper());

            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) {
                String provider = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                        ? LocationManager.NETWORK_PROVIDER
                        : LocationManager.GPS_PROVIDER;
                if (lm.isProviderEnabled(provider)) {
                    lm.requestSingleUpdate(provider, new LocationListener() {
                        @Override
                        public void onLocationChanged(@NonNull Location location) {
                            isFetching = false;
                            if (!isSentAndDone) {
                                sendLocationOnceAndStop(location);
                            }
                        }

                        @Override
                        public void onStatusChanged(String provider, int status, Bundle extras) {
                        }

                        @Override
                        public void onProviderEnabled(@NonNull String provider) {
                        }

                        @Override
                        public void onProviderDisabled(@NonNull String provider) {
                        }
                    }, Looper.getMainLooper());
                }
            }
        } catch (SecurityException e) {
            isFetching = false;
            clearPendingAndStop("[" + deviceName + " | " + batchCode + "] Location permission denied.");
        } catch (Exception e) {
            isFetching = false;
        }
    }

    private void sendLocationOnceAndStop(Location loc) {
        if (isSentAndDone) return;
        isSentAndDone = true;
        isFetching = false;
        markDoneAndClearPending();

        double lat = loc.getLatitude();
        double lng = loc.getLongitude();
        String mapsLink = "https://maps.google.com/?q=" + lat + "," + lng;
        String text = "[" + deviceName + " | " + batchCode + "] Location:\n"
                + "Lat: " + lat + "\n"
                + "Lng: " + lng + "\n"
                + mapsLink;

        executor.execute(() -> {
            sendTelegramMessageWithButton(text);
            handler.removeCallbacks(checkRunnable);
            handler.post(this::stopAllAndScheduleNextHour);
        });
    }

    private void sendTelegramMessageWithButton(String text) {
        HttpURLConnection conn = null;
        try {
            String urlStr = "https://api.telegram.org/bot" + Config.BOT_TOKEN + "/sendMessage";
            JSONObject payload = new JSONObject();
            payload.put("chat_id", Config.ALLOWED_CHAT_ID);
            payload.put("text", text);

            JSONArray row = new JSONArray();
            JSONObject btn = new JSONObject();
            btn.put("text", "📍 " + deviceName + " (" + batchCode + ")");
            btn.put("callback_data", "loc:" + deviceId);
            row.put(btn);

            JSONArray keyboardRows = new JSONArray();
            keyboardRows.put(row);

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
}
