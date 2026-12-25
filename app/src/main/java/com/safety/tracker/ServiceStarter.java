package com.safety.tracker;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

public class ServiceStarter {

    private static final int WATCHDOG_REQ_CODE = 7001;
    private static final long WATCHDOG_INTERVAL_MS = 5 * 60 * 1000L; // har 5 minute mein check

    public static void startTrackerService(Context context) {
        try {
            Intent serviceIntent = new Intent(context, TrackerService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent);
            } else {
                context.startService(serviceIntent);
            }
        } catch (Exception ignored) {
        }
    }

    public static void scheduleWatchdog(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;

            Intent intent = new Intent(context, WatchdogReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(context, WATCHDOG_REQ_CODE, intent, flags);

            long triggerAt = SystemClock.elapsedRealtime() + WATCHDOG_INTERVAL_MS;
            am.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    WATCHDOG_INTERVAL_MS,
                    pi
            );
        } catch (Exception ignored) {
        }
    }
}
