package com.safety.tracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class WatchdogReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        DeviceInfo.getOrSaveDeviceName(context);
        DeviceInfo.getOrSaveDeviceId(context);

        if (ServiceStarter.isInHourlyLastMinutesWindow()) {
            ServiceStarter.startPollService(context);
        }
        ServiceStarter.scheduleNextHourlyWindow(context);
    }
}
