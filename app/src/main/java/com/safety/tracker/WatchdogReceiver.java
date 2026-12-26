package com.safety.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class WatchdogReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            DeviceInfo.getOrSaveDeviceName(context);
            DeviceInfo.getOrSaveDeviceId(context);
            DeviceInfo.getOrSaveBatchCode(context);

            ServiceStarter.startPollService(context);
            ServiceStarter.scheduleNextTenMinuteWindow(context);
        } catch (Exception ignored) {
        }
    }
}
