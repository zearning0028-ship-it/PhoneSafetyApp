package com.safety.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            try {
                DeviceInfo.getOrSaveDeviceName(context);
                DeviceInfo.getOrSaveDeviceId(context);
                DeviceInfo.getOrSaveBatchCode(context);
                ServiceStarter.scheduleNextTenMinuteWindow(context);
                ServiceStarter.startPollService(context);
            } catch (Exception ignored) {
            }
        }
    }
}
