package com.passatb7.headunit;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;

/**
 * Accelerometer Park Guard + Driving Incident Detector + Sentry Micro-Vibration Watch.
 * Runs sensor callbacks on a dedicated HandlerThread so DB/network callbacks never block the UI Looper.
 */
public final class SensorGuard implements SensorEventListener {
    public interface Listener {
        void onParkShockDetected(float deltaG);
        void onDriveImpactDetected(float deltaG);
        void onSentryMotionDetected(float deltaG);
    }

    private final SensorManager sm;
    private final Sensor accel;
    private final Listener listener;
    private HandlerThread sensorThread;
    private Handler sensorHandler;
    private volatile boolean registered = false;
    private volatile boolean carParked = true;
    private volatile boolean sentryArmed = false;
    private float baseMag = 9.81f;
    private boolean hasBase = false;
    private long lastParkTriggerMs = 0L;
    private long lastDriveTriggerMs = 0L;
    private long lastSentryTriggerMs = 0L;

    public SensorGuard(Context ctx, Listener listener) {
        this.listener = listener;
        this.sm = (SensorManager) ctx.getApplicationContext().getSystemService(Context.SENSOR_SERVICE);
        this.accel = sm != null ? sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) : null;
    }

    private void ensureHandler() {
        if (sensorThread == null) {
            sensorThread = new HandlerThread("Pb7SensorGuard");
            sensorThread.start();
            sensorHandler = new Handler(sensorThread.getLooper());
        }
    }

    public synchronized void updateState(boolean parked, boolean sentryLoop, boolean driving) {
        if (accel == null || sm == null) return;
        carParked = parked;
        sentryArmed = sentryLoop;
        boolean want = parked || sentryLoop || driving;
        if (want && !registered) {
            ensureHandler();
            registered = true;
            hasBase = false;
            try {
                sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_NORMAL, sensorHandler);
            } catch (Throwable ignored) {}
        } else if (!want && registered) {
            registered = false;
            try { sm.unregisterListener(this); } catch (Throwable ignored) {}
        }
    }

    public synchronized void stop() {
        registered = false;
        if (sm != null) {
            try { sm.unregisterListener(this); } catch (Throwable ignored) {}
        }
        if (sensorThread != null) {
            try { sensorThread.quitSafely(); } catch (Throwable ignored) {}
            sensorThread = null;
            sensorHandler = null;
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!registered || event == null || event.values == null || event.values.length < 3) return;
        float mag = (float) Math.sqrt(
                event.values[0] * event.values[0]
                + event.values[1] * event.values[1]
                + event.values[2] * event.values[2]);
        if (!hasBase) {
            baseMag = mag;
            hasBase = true;
            return;
        }
        float delta = Math.abs(mag - baseMag);
        baseMag = baseMag * 0.9f + mag * 0.1f;
        float deltaG = delta / 9.81f;
        long now = System.currentTimeMillis();
        if (carParked) {
            if (deltaG >= 0.45f && (now - lastParkTriggerMs) >= 45_000L) {
                lastParkTriggerMs = now;
                if (listener != null) listener.onParkShockDetected(deltaG);
            } else if (sentryArmed && deltaG >= 0.18f && (now - lastSentryTriggerMs) >= 15_000L) {
                lastSentryTriggerMs = now;
                if (listener != null) listener.onSentryMotionDetected(deltaG);
            }
        } else {
            if (deltaG >= 0.72f && (now - lastDriveTriggerMs) >= 20_000L) {
                lastDriveTriggerMs = now;
                if (listener != null) listener.onDriveImpactDetected(deltaG);
            }
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}
}
