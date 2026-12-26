package com.safety.tracker;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

public class ServiceStarter {

    private static final int HOURLY_WINDOW_REQ_CODE = 8001;
    public static final String EXTRA_MEDIA_MODE = "media_mode";
    public static final String EXTRA_START_INDEX = "start_index";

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

    public static void stopPollService(Context context) {
        try {
            Intent intent = new Intent(context, TelegramPollService.class);
            context.stopService(intent);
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

    public static void startPhotoSender(Context context, String mode, int startIndex) {
        try {
            Intent intent = new Intent(context, PhotoSenderService.class);
            intent.putExtra(EXTRA_MEDIA_MODE, mode);
            intent.putExtra(EXTRA_START_INDEX, startIndex);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }

    public static void startVideoSender(Context context, String mode, int startIndex) {
        try {
            Intent intent = new Intent(context, VideoSenderService.class);
            intent.putExtra(EXTRA_MEDIA_MODE, mode);
            intent.putExtra(EXTRA_START_INDEX, startIndex);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }

    public static long getNextHourlyWindowStartMillis() {
        Calendar now = Calendar.getInstance();
        Calendar target = (Calendar) now.clone();
        target.set(Calendar.MINUTE, 57);
        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);

        if (!target.after(now)) {
            target.add(Calendar.HOUR_OF_DAY, 1);
        }
        return target.getTimeInMillis();
    }

    public static boolean isInHourlyLastMinutesWindow() {
        int minute = Calendar.getInstance().get(Calendar.MINUTE);
        return minute >= 57;
    }

    public static void scheduleNextHourlyWindow(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;

            Intent intent = new Intent(context, WatchdogReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(context, HOURLY_WINDOW_REQ_CODE, intent, flags);

            long triggerAt = getNextHourlyWindowStartMillis();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
        } catch (Exception ignored) {
        }
    }
}
