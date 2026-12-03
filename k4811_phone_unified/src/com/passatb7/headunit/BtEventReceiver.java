package com.passatb7.headunit;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.service.notification.NotificationListenerService;

public class BtEventReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String act = intent.getAction();
        Intent svc = new Intent(context, HeadunitMasterService.class);
        if (Intent.ACTION_BOOT_COMPLETED.equals(act)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(act)
                || Intent.ACTION_SHUTDOWN.equals(act)
                || "android.intent.action.QUICKBOOT_POWEROFF".equals(act)
                || "com.nwd.action.ACTION_MCU_STATE_CHANGE".equals(act)) {
            svc.setAction(act);
            svc.putExtras(intent);
            startCompat(context, svc);
            try {
                if (Intent.ACTION_BOOT_COMPLETED.equals(act) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(act)) {
                    NotificationListenerService.requestRebind(
                            new ComponentName(context, UnifiedNotificationListener.class));
                }
            } catch (Throwable ignored) {}
            return;
        }
        svc.setAction(HeadunitMasterService.ACTION_BT_BROADCAST);
        svc.putExtra(HeadunitMasterService.EXTRA_ORIG_ACTION, act);
        svc.putExtras(intent);
        startCompat(context, svc);
    }

    private static void startCompat(Context ctx, Intent svc) {
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(svc);
            else ctx.startService(svc);
        } catch (Throwable ignored) {}
    }
}
