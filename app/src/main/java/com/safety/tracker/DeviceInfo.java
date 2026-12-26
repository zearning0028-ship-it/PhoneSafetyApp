package com.safety.tracker;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import android.text.TextUtils;

import java.util.Locale;

public class DeviceInfo {

    private static final String PREFS_NAME = "safety_prefs";
    private static final String KEY_DEVICE_NAME = "saved_device_name";
    private static final String KEY_DEVICE_ID = "saved_device_id";
    private static final String KEY_BATCH_CODE = "saved_batch_code";
    private static final String KEY_SHORTCUT_KEYWORD = "saved_shortcut_keyword";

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
        } else if (model.toLowerCase(Locale.ROOT).startsWith(manufacturer.toLowerCase(Locale.ROOT))) {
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
            String raw = getOrSaveDeviceName(context) + "_" + Build.MANUFACTURER + "_" + Build.MODEL;
            id = Integer.toHexString(raw.hashCode());
        }

        prefs.edit().putString(KEY_DEVICE_ID, id).apply();
        return id;
    }

    // Device ID par based permanent batch code taaki reinstall ke baad bhi na badle
    public static String getOrSaveBatchCode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String devId = getOrSaveDeviceId(context);
        int codeNum = 1000 + (Math.abs(devId.hashCode()) % 9000);
        String code = "B-" + codeNum;

        String saved = prefs.getString(KEY_BATCH_CODE, null);
        if (!code.equals(saved)) {
            prefs.edit().putString(KEY_BATCH_CODE, code).apply();
        }
        return code;
    }

    public static void saveShortcutKeyword(Context context, String keyword) {
        if (TextUtils.isEmpty(keyword)) return;
        String clean = keyword.trim().toLowerCase(Locale.ROOT);
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_SHORTCUT_KEYWORD, clean)
                .apply();
    }

    public static String getShortcutKeyword(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SHORTCUT_KEYWORD, "");
    }

    public static boolean matchesTarget(Context context, String target) {
        if (TextUtils.isEmpty(target)) return false;
        String t = target.trim().toLowerCase(Locale.ROOT);
        String devId = getOrSaveDeviceId(context).toLowerCase(Locale.ROOT);
        String batch = getOrSaveBatchCode(context).toLowerCase(Locale.ROOT);
        String shortcut = getShortcutKeyword(context).toLowerCase(Locale.ROOT);

        if (t.equals(devId) || t.equals(batch)) return true;
        if (!TextUtils.isEmpty(shortcut) && t.equals(shortcut)) return true;
        return false;
    }

    private static String capitalize(String s) {
        if (TextUtils.isEmpty(s)) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
