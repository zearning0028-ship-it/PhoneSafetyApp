package com.safety.tracker;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

public class ServiceStarter {

    private static final int TEN_MIN_WINDOW_REQ_CODE = 8002;
    private static final int INTERVAL_MINUTES = 10;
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

    public static long getNextTenMinuteSlotMillis() {
        Calendar now = Calendar.getInstance();
        Calendar target = (Calendar) now.clone();
        int currentMin = now.get(Calendar.MINUTE);
        int nextSlotMin = ((currentMin / INTERVAL_MINUTES) + 1) * INTERVAL_MINUTES;

        target.set(Calendar.SECOND, 0);
        target.set(Calendar.MILLISECOND, 0);

        if (nextSlotMin >= 60) {
            target.add(Calendar.HOUR_OF_DAY, 1);
            target.set(Calendar.MINUTE, nextSlotMin % 60);
        } else {
            target.set(Calendar.MINUTE, nextSlotMin);
        }
        return target.getTimeInMillis();
    }

    public static void scheduleNextTenMinuteWindow(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;

            Intent intent = new Intent(context, WatchdogReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(context, TEN_MIN_WINDOW_REQ_CODE, intent, flags);

            long triggerAt = getNextTenMinuteSlotMillis();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi);
            }
        } catch (Exception ignored) {
        }
    }
}
