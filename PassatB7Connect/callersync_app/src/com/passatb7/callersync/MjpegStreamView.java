package com.passatb7.callersync;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.ImageView;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;

/**
 * Tri-mode 360 camera viewer:
 * 1) HTTP MJPEG stream (:8555/stream.mjpeg) over Hotspot / Wi-Fi / Tailscale
 * 2) Pure Bluetooth SPP Snapshot Loop when Hotspot isn't connected
 * 3) Mobile 4G/5G E2E Encrypted Cloud Relay when far away from car (zero extra APKs!)
 */
public final class MjpegStreamView extends ImageView {
    public interface StatusListener {
        void onStreamStatus(String msg);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;
    private volatile Thread thread;
    private StatusListener statusListener;
    private int overlaySteerDeg = 0;
    private final int[] overlayRadar = new int[]{-1,-1,-1,-1,-1,-1,-1,-1};
    private final Paint overlayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public MjpegStreamView(Context ctx) {
        super(ctx);
        setBackgroundColor(Color.BLACK);
        setScaleType(ScaleType.FIT_CENTER);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(26f);
        textPaint.setFakeBoldText(true);
    }

    public boolean isStreaming() {
        return running;
    }

    public void updateOverlays(int steerDeg, String radarCsv) {
        overlaySteerDeg = steerDeg;
        if (!TextUtils.isEmpty(radarCsv)) {
            String[] p = radarCsv.split(",");
            for (int i = 0; i < Math.min(8, p.length); i++) {
                try { overlayRadar[i] = Integer.parseInt(p[i].trim()); } catch (Throwable ignored) {}
            }
        }
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Draw curved CAN Steering Trajectory lines if wheel is turned or stream is running
        if (running || Math.abs(overlaySteerDeg) > 3) {
            float bend = Math.max(-w * 0.34f, Math.min(w * 0.34f, (overlaySteerDeg / 540f) * w * 0.34f));
            overlayPaint.setStyle(Paint.Style.STROKE);
            overlayPaint.setStrokeWidth(4f);
            overlayPaint.setColor(0xBB38BDF8);
            Path left = new Path();
            left.moveTo(w * 0.30f, h * 0.96f);
            left.quadTo(w * 0.32f + bend * 0.45f, h * 0.72f, w * 0.38f + bend, h * 0.56f);
            Path right = new Path();
            right.moveTo(w * 0.70f, h * 0.96f);
            right.quadTo(w * 0.68f + bend * 0.45f, h * 0.72f, w * 0.62f + bend, h * 0.56f);
            c.drawPath(left, overlayPaint);
            c.drawPath(right, overlayPaint);

            // 8-zone CAN PDC Radar proximity bumper bars (Front top, Rear bottom)
            overlayPaint.setStyle(Paint.Style.FILL);
            float bw = w * 0.10f;
            float gap = 6f;
            float startX = (w - (4f * bw + 3f * gap)) * 0.5f;
            for (int i = 0; i < 4; i++) {
                int fl = overlayRadar[i];
                if (fl > 0) {
                    overlayPaint.setColor(fl >= 4 ? 0xDDEF4444 : (fl >= 2 ? 0xDDF59E0B : 0xDD22C55E));
                    float x = startX + i * (bw + gap);
                    c.drawRoundRect(x, 10f, x + bw, 22f, 5f, 5f, overlayPaint);
                }
                int rl = overlayRadar[i + 4];
                if (rl > 0) {
                    overlayPaint.setColor(rl >= 4 ? 0xDDEF4444 : (rl >= 2 ? 0xDDF59E0B : 0xDD22C55E));
                    float x = startX + i * (bw + gap);
                    c.drawRoundRect(x, h - 22f, x + bw, h - 10f, 5f, 5f, overlayPaint);
                }
            }
            if (Math.abs(overlaySteerDeg) > 1) {
                c.drawText("Steer " + overlaySteerDeg + "°", 16f, 44f, textPaint);
            }
        }
    }

    public void setStatusListener(StatusListener l) {
        this.statusListener = l;
    }

    public synchronized void startSmartStream(final Context ctx, final String host, final String viewMode) {
        stopStream();
        running = true;
        postStatus("Connecting 360 live stream...");
        thread = new Thread(new Runnable() {
            @Override
            public void run() {
                int mode = AssistantApiClient.getTransportMode(ctx);
                if (mode == AssistantApiClient.MODE_AUTO) {
                    String mjpegUrl = "http://" + host + ":" + AssistantApiClient.AVM_HTTP_PORT
                            + "/stream.mjpeg?view=" + viewMode + "&t=" + System.currentTimeMillis();
                    if (tryHttpMjpegLoop(ctx, host, mjpegUrl)) return;
                }
                if (running && (mode == AssistantApiClient.MODE_BT_ONLY
                        || (mode == AssistantApiClient.MODE_AUTO && BluetoothRpcClient.getInstance().isConnected()))) {
                    runSnapshotLoop(ctx, host, viewMode, "Bluetooth SPP (~2 fps)");
                    return;
                }
                if (running && !TextUtils.isEmpty(RemoteRelayClient.getPairingKey(ctx))) {
                    runSnapshotLoop(ctx, host, viewMode, "4G Cloud Relay (E2E)");
                    return;
                }
                postStatus("360 offline — pair locally once in Sync tab to enable 4G Cloud Relay!");
            }
        }, "Pb7CameraView");
        thread.setDaemon(true);
        thread.start();
    }

    private static final int MAX_JPEG_BYTES = 2 * 1024 * 1024;
    private volatile HttpURLConnection activeConn;
    private final java.util.concurrent.atomic.AtomicReference<Bitmap> pendingFrame = new java.util.concurrent.atomic.AtomicReference<>();
    private final Runnable applyFrameRunnable = new Runnable() {
        @Override public void run() {
            Bitmap bmp = pendingFrame.getAndSet(null);
            if (bmp != null && running) setImageBitmap(bmp);
        }
    };

    @Override
    protected void onDetachedFromWindow() {
        stopStream();
        main.removeCallbacksAndMessages(null);
        pendingFrame.set(null);
        super.onDetachedFromWindow();
    }

    public synchronized void stopStream() {
        running = false;
        final HttpURLConnection c = activeConn;
        activeConn = null;
        if (c != null) {
            new Thread(new Runnable() {
                @Override public void run() {
                    try { c.disconnect(); } catch (Throwable ignored) {}
                }
            }, "Pb7CamClose").start();
        }
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        pendingFrame.set(null);
    }

    private void postStatus(final String s) {
        final StatusListener l = statusListener;
        if (l != null) {
            main.post(new Runnable() {
                @Override public void run() { l.onStreamStatus(s); }
            });
        }
    }

    private boolean tryHttpMjpegLoop(Context ctx, String host, String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = AssistantApiClient.openConnectionForUrl(ctx, urlStr, host);
            activeConn = conn;
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(6000);
            if (conn.getResponseCode() != 200) return false;
            postStatus("LIVE 360 MJPEG (Wi-Fi / Hotspot)");
            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 32768)) {
                ByteArrayOutputStream jpegBuf = new ByteArrayOutputStream(65536);
                int prev = -1;
                boolean inJpeg = false;
                byte[] chunk = new byte[4096];
                while (running) {
                    int n = in.read(chunk);
                    if (n < 0) break;
                    for (int i = 0; i < n; i++) {
                        int b = chunk[i] & 0xFF;
                        if (!inJpeg) {
                            if (prev == 0xFF && b == 0xD8) {
                                inJpeg = true;
                                jpegBuf.reset();
                                jpegBuf.write(0xFF);
                                jpegBuf.write(0xD8);
                            }
                        } else {
                            if (jpegBuf.size() >= MAX_JPEG_BYTES) {
                                inJpeg = false;
                                jpegBuf.reset();
                            } else {
                                jpegBuf.write(b);
                                if (prev == 0xFF && b == 0xD9) {
                                    inJpeg = false;
                                    byte[] frameBytes = jpegBuf.toByteArray();
                                    Bitmap bmpTmp = null;
                                    try { bmpTmp = BitmapFactory.decodeByteArray(frameBytes, 0, frameBytes.length); } catch (OutOfMemoryError ignored) {}
                                    if (bmpTmp != null && running) {
                                        if (pendingFrame.getAndSet(bmpTmp) == null) {
                                            main.post(applyFrameRunnable);
                                        }
                                    }
                                }
                            }
                        }
                        prev = b;
                    }
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (activeConn == conn) activeConn = null;
            if (conn != null) conn.disconnect();
        }
    }

    private void runSnapshotLoop(Context ctx, String host, String viewMode, String label) {
        postStatus("Connecting 360 via " + label + "...");
        int frames = 0;
        while (running) {
            try {
                byte[] jpg = AssistantApiClient.fetchSnapshotBytes(ctx, host, viewMode);
                if (jpg != null && jpg.length > 512) {
                    Bitmap bmpTmp = null;
                    try { bmpTmp = BitmapFactory.decodeByteArray(jpg, 0, jpg.length); } catch (OutOfMemoryError ignored) {}
                    final Bitmap bmp = bmpTmp;
                    if (bmp != null && running) {
                        frames++;
                        final int fc = frames;
                        final int kb = Math.max(1, jpg.length / 1024);
                        final String via = AssistantApiClient.sUsingRelay ? "4G Cloud Relay (E2E)"
                                : (AssistantApiClient.sUsingBluetooth ? "Bluetooth SPP" : label);
                        main.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!running) return;
                                setImageBitmap(bmp);
                                postStatus(String.format(java.util.Locale.US,
                                        "LIVE 360 [%s] · Frame #%d (%d KB)", via, fc, kb));
                            }
                        });
                    }
                } else {
                    postStatus("Waiting for car 360 frame (" + label + ") — car & AVM cameras must have power");
                    Thread.sleep(1600L);
                    continue;
                }
                Thread.sleep(AssistantApiClient.sUsingRelay ? 120L : 250L);
            } catch (InterruptedException ie) {
                break;
            } catch (Throwable ignored) {
                try { Thread.sleep(1200L); } catch (InterruptedException ignored2) { break; }
            }
        }
    }
}
