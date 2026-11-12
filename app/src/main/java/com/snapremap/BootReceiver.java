package com.snapremap;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Only here to start the app process at boot; App binds the service once Shizuku is up. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        App.get().ensureBound();
    }
}
