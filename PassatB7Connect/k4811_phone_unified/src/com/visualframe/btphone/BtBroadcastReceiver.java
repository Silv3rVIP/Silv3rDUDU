package com.visualframe.btphone;

import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import com.passatb7.headunit.HeadunitMasterService;

/** OEM com.nwd.btbroad.service.ACTION_START compatibility trampoline. */
public class BtBroadcastReceiver extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Intent svc = new Intent(this, HeadunitMasterService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
            else startService(svc);
        } catch (Throwable ignored) {}
        stopSelf(startId);
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
