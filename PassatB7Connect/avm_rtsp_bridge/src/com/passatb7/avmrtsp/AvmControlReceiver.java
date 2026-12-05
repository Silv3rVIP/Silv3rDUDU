package com.passatb7.avmrtsp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class AvmControlReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context != null) {
            LocalRtspBridge.init(context.getApplicationContext());
        }
        LocalRtspBridge.handleControlIntent(intent);
    }
}
