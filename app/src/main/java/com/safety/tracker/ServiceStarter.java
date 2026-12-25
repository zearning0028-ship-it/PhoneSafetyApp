package com.safety.tracker;

import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class ServiceStarter {

    public static void startPollService(Context context) {
        try {
            Intent intent = new Intent(context, TelegramPollService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }

    public static void startLocationSender(Context context) {
        try {
            Intent intent = new Intent(context, LocationSenderService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }
}
