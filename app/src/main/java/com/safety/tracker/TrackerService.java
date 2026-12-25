package com.safety.tracker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

public class TrackerService extends Service {

    private static final String CHANNEL_ID = "tracker_bridge_channel";

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(203, buildNotification());
        ServiceStarter.scheduleWatchdog(this);
        ServiceStarter.startPollService(this);
        stopSelf();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ServiceStarter.scheduleWatchdog(this);
        ServiceStarter.startPollService(this);
        stopSelf();
        return START_NOT_STICKY;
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
                    "Safety Bridge",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Safety Bridge")
                .setContentText("Starting command listener")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .build();
    }
}
