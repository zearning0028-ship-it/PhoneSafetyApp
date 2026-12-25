package com.safety.tracker;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_PERMISSIONS = 101;
    private static final String PREFS_NAME = "SafetyPrefs";

    private EditText etDeviceName, etBotToken, etChatId;
    private TextView tvStatus;
    private LocationManager locationManager;
    private LocationListener singleShotListener;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        etDeviceName = findViewById(R.id.etDeviceName);
        etBotToken = findViewById(R.id.etBotToken);
        etChatId = findViewById(R.id.etChatId);
        tvStatus = findViewById(R.id.tvStatus);

        Button btnRequestPerm = findViewById(R.id.btnRequestPerm);
        Button btnSaveConfig = findViewById(R.id.btnSaveConfig);
        Button btnTestSend = findViewById(R.id.btnTestSend);

        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);

        loadSavedConfig();

        btnRequestPerm.setOnClickListener(v -> requestNeededPermissions());

        btnSaveConfig.setOnClickListener(v -> {
            saveConfig();
            tvStatus.setText("Status: Settings saved");
        });

        btnTestSend.setOnClickListener(v -> {
            saveConfig();
            fetchLocationOnceAndSend();
        });
    }

    private void loadSavedConfig() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        etDeviceName.setText(prefs.getString("device_name", "My_Phone"));
        etBotToken.setText(prefs.getString("bot_token", ""));
        etChatId.setText(prefs.getString("chat_id", ""));
    }

    private void saveConfig() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        prefs.edit()
                .putString("device_name", etDeviceName.getText().toString().trim())
                .putString("bot_token", etBotToken.getText().toString().trim())
                .putString("chat_id", etChatId.getText().toString().trim())
                .apply();
    }

    private void requestNeededPermissions() {
        List<String> needed = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }

        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), REQ_PERMISSIONS);
        } else {
            tvStatus.setText("Status: Location permission already granted");
        }
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean isAnyLocationProviderEnabled() {
        if (locationManager == null) return false;
        boolean gps = false;
        boolean network = false;
        try {
            gps = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Exception ignored) {}
        try {
            network = locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception ignored) {}
        return gps || network;
    }

    private void fetchLocationOnceAndSend() {
        if (!hasLocationPermission()) {
            tvStatus.setText("Status: Please grant Location permission first");
            requestNeededPermissions();
            return;
        }

        if (!isAnyLocationProviderEnabled()) {
            tvStatus.setText("Status: Location is OFF. Turn Location ON to send once.");
            return;
        }

        String token = etBotToken.getText().toString().trim();
        String chatId = etChatId.getText().toString().trim();
        String deviceName = etDeviceName.getText().toString().trim();

        if (token.isEmpty() || chatId.isEmpty()) {
            tvStatus.setText("Status: Enter Bot Token and Chat ID first");
            return;
        }

        tvStatus.setText("Status: Getting one-time location...");

        try {
            Location lastKnown = null;
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lastKnown = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            }
            if (lastKnown == null && locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lastKnown = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            }

            if (lastKnown != null) {
                sendLocationToTelegram(token, chatId, deviceName, lastKnown.getLatitude(), lastKnown.getLongitude());
                return;
            }

            // Agar lastKnown null hai to ek single update lekar turant listener remove kar denge
            singleShotListener = new LocationListener() {
                @Override
                public void onLocationChanged(Location location) {
                    locationManager.removeUpdates(this);
                    sendLocationToTelegram(token, chatId, deviceName, location.getLatitude(), location.getLongitude());
                }

                @Override
                public void onStatusChanged(String provider, int status, Bundle extras) {}

                @Override
                public void onProviderEnabled(String provider) {}

                @Override
                public void onProviderDisabled(String provider) {}
            };

            String provider = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
            locationManager.requestLocationUpdates(provider, 0L, 0f, singleShotListener);

        } catch (SecurityException se) {
            tvStatus.setText("Status: SecurityException - check permission");
        } catch (Exception e) {
            tvStatus.setText("Status: Error - " + e.getMessage());
        }
    }

    private void sendLocationToTelegram(String token, String chatId, String deviceName, double lat, double lon) {
        new Thread(() -> {
            try {
                String mapLink = "https://maps.google.com/?q=" + lat + "," + lon;
                String text = "Device: " + deviceName + "\nLocation:\n" + mapLink;

                String urlStr = "https://api.telegram.org/bot" + token + "/sendMessage";
                String postData = "chat_id=" + URLEncoder.encode(chatId, StandardCharsets.UTF_8.name())
                        + "&text=" + URLEncoder.encode(text, StandardCharsets.UTF_8.name());

                URL url = new URL(urlStr);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setDoOutput(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(postData.getBytes(StandardCharsets.UTF_8));
                }

                int code = conn.getResponseCode();
                conn.disconnect();

                runOnUiThread(() -> {
                    if (code == 200) {
                        tvStatus.setText("Status: Sent once to Telegram (" + lat + ", " + lon + ")");
                    } else {
                        tvStatus.setText("Status: Telegram HTTP code " + code);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> tvStatus.setText("Status: Send failed - " + e.getMessage()));
            }
        }).start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (locationManager != null && singleShotListener != null) {
            try {
                locationManager.removeUpdates(singleShotListener);
            } catch (Exception ignored) {}
        }
    }
}
