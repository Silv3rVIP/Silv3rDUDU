package com.visualframe.btphone;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.service.notification.NotificationListenerService;
import com.passatb7.headunit.HeadunitMasterService;
import com.passatb7.headunit.UnifiedNotificationListener;

public class BootCompletedReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            Intent svc = new Intent(context, HeadunitMasterService.class);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(svc);
            else context.startService(svc);
        } catch (Throwable ignored) {}
        try {
            NotificationListenerService.requestRebind(
                    new ComponentName(context, UnifiedNotificationListener.class));
        } catch (Throwable ignored) {}
    }
}
