package com.safety.tracker;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;

public class DeviceInfo {

    private static final String PREFS_NAME = "safety_prefs";
    private static final String KEY_DEVICE_NAME = "saved_device_name";
    private static final String KEY_DEVICE_ID = "saved_device_id";

    public static String getOrSaveDeviceName(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String saved = prefs.getString(KEY_DEVICE_NAME, null);
        if (!TextUtils.isEmpty(saved)) {
            return saved;
        }

        String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER.trim() : "";
        String model = Build.MODEL != null ? Build.MODEL.trim() : "";

        String name;
        if (TextUtils.isEmpty(manufacturer)) {
            name = TextUtils.isEmpty(model) ? "Android Device" : model;
        } else if (model.toLowerCase().startsWith(manufacturer.toLowerCase())) {
            name = capitalize(model);
        } else {
            name = capitalize(manufacturer) + " " + model;
        }

        prefs.edit().putString(KEY_DEVICE_NAME, name).apply();
        return name;
    }

    public static String getOrSaveDeviceId(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String saved = prefs.getString(KEY_DEVICE_ID, null);
        if (!TextUtils.isEmpty(saved)) {
            return saved;
        }

        String id = null;
        try {
            id = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ANDROID_ID
            );
        } catch (Exception ignored) {
        }

        if (TextUtils.isEmpty(id)) {
            String raw = getOrSaveDeviceName(context) + "_" + Build.FINGERPRINT;
            id = Integer.toHexString(raw.hashCode());
        }

        prefs.edit().putString(KEY_DEVICE_ID, id).apply();
        return id;
    }

    private static String capitalize(String s) {
        if (TextUtils.isEmpty(s)) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
