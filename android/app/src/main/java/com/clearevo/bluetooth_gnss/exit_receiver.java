package com.clearevo.bluetooth_gnss;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

// "Exit app" on the notification: no screen opens for it. Not exported: only our own notification sends it.
public final class exit_receiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        app_exit.run(context.getApplicationContext(), "notification");
    }
}
