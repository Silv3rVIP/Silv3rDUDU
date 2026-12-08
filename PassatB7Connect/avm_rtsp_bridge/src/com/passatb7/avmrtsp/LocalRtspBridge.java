package com.passatb7.avmrtsp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCrypto;
import android.media.MediaFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Surface;
import cn.ivicar.sdk.nativelib.RtspNative;
import com.ivicar.common.camera.GridCamera;
import com.ivicar.modules.record.helper.RecordPathHelper;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Local RTSP (:8554/ivicar) + HTTP MJPEG / Snapshot / DVR Server (:8555)
 * injected into com.ivicar.avm for PassatB7 Unified Headunit & Phone Assistant.
 *
 * Frame capture performs only a lightweight bulk copy on the camera/render thread
 * and offloads scaling, JPEG compression, and H.264 MediaCodec encoding to a
 * dedicated background worker thread so the 360 GL UI never lags.
 */
public final class LocalRtspBridge {
    public static final String ACTION_CONTROL = "com.passatb7.avm.RTSP_CONTROL";
    public static final int RTSP_PORT = 8554;
    public static final int HTTP_PORT = 8555;
    private static final String TAG = "PassatB7AvmRtsp";
    private static final int OUT_W = 1280;
    private static final int OUT_H = 720;
    private static final int TARGET_FPS = 12;

    // GridCameraImageReader stacks 4 camera frames vertically:
    // slice 0=Rear, 1=Left, 2=Right, 3=Front (per avmManage & AMapManager data[3]).
    private static final int[] QUAD_SLICES = {3, 0, 1, 2};

    private static volatile Context sCtx;
    private static volatile RtspNative sRtspNative;
    private static volatile boolean sInitialized = false;
    private static volatile boolean sForceRtsp = false;
    private static volatile boolean sRtspSocketActive = false;
    private static volatile long sForceRtspUntilMs = 0L;
    private static volatile long sLastFrameMs = 0L;
    private static volatile int sViewMode = -1; // -1=quad, 0=front, 1=right, 2=rear, 3=left

    private static final AtomicInteger sMjpegClients = new AtomicInteger(0);
    private static final CopyOnWriteArrayList<MjpegSession> sSessions = new CopyOnWriteArrayList<>();
    private static final Object WORK_LOCK = new Object();
    private static final Object SNAP_WAIT_LOCK = new Object();

    private static MediaCodec sCodec;
    private static final MediaCodec.BufferInfo sCodecInfo = new MediaCodec.BufferInfo();
    private static final byte[] sReusableNv21 = new byte[(OUT_W * OUT_H * 3) / 2];
    private static final ByteArrayOutputStream sJpegBaos = new ByteArrayOutputStream(65536);

    // Pre-allocated staging buffers for non-blocking offload from AvmRenderThread
    private static byte[] sStageY = new byte[0];
    private static byte[] sStageU = new byte[0];
    private static byte[] sStageV = new byte[0];
    private static int sJobWidth = 0;
    private static int sJobSliceH = 0;
    private static int sJobYRowLen = 0;
    private static int sJobURowLen = 0;
    private static int sJobVRowLen = 0;
    private static int sJobYPixStride = 1;
    private static int sJobUPixStride = 1;
    private static int sJobVPixStride = 1;
    private static boolean sJobSingleSlice = false;
    private static int sJobView = -1;
    private static boolean sJobNeedRtsp = false;
    private static boolean sJobNeedMjpeg = false;
    private static volatile boolean sJobPending = false;
    private static volatile boolean sWorkerBusy = false;

    private static volatile byte[] sLatestJpeg = null;
    private static volatile int sLatestJpegView = -99;
    private static volatile long sLatestJpegSeq = 0L;
    private static volatile int sPendingSnapView = -99;
    private static volatile long sLastCaptureMs = 0L;
    private static long sFrameIndex = 0L;
    private static volatile boolean sRequestSyncFrame = false;

    private LocalRtspBridge() {
    }

    public static synchronized void init(Context context) {
        if (sInitialized) {
            return;
        }
        sInitialized = true;
        sCtx = context != null ? context.getApplicationContext() : null;
        try {
            RtspNative rtspNative = new RtspNative();
            rtspNative.init(TARGET_FPS, RTSP_PORT);
            rtspNative.start();
            sRtspNative = rtspNative;
            Log.i(TAG, "Local RTSP server started on :8554/ivicar");
        } catch (Throwable th) {
            Log.e(TAG, "Failed to start RtspNative", th);
        }
        if (sCtx != null) {
            try {
                sCtx.registerReceiver(new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context ctx, Intent intent) {
                        handleControlIntent(intent);
                    }
                }, new IntentFilter(ACTION_CONTROL));
            } catch (Throwable th) {
                Log.w(TAG, "Receiver reg warn", th);
            }
        }
        Thread encodeThread = new Thread(new Runnable() {
            @Override
            public void run() {
                runEncodeWorker();
            }
        }, "PassatB7AvmEncode");
        encodeThread.setPriority(Thread.NORM_PRIORITY - 1);
        encodeThread.setDaemon(true);
        encodeThread.start();

        Thread httpThread = new Thread(new Runnable() {
            @Override
            public void run() {
                runHttpServer();
            }
        }, "PassatB7AvmHttp");
        httpThread.setDaemon(true);
        httpThread.start();

        Thread rtspWatch = new Thread(new Runnable() {
            @Override
            public void run() {
                runRtspClientWatcher();
            }
        }, "PassatB7RtspWatch");
        rtspWatch.setDaemon(true);
        rtspWatch.start();
    }

    public static void handleControlIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String cmd = intent.getStringExtra("cmd");
        String view = intent.getStringExtra("view");
        if (TextUtils.isEmpty(view)) {
            view = intent.getStringExtra("mode");
        }
        if (!TextUtils.isEmpty(view)) {
            setViewByName(view);
        }
        if ("start".equalsIgnoreCase(cmd)) {
            boolean wasActive = sForceRtsp && System.currentTimeMillis() < sForceRtspUntilMs;
            sForceRtsp = true;
            // Short 20s warm-up; real RTSP clients stay active via sRtspSocketActive
            sForceRtspUntilMs = System.currentTimeMillis() + 20_000L;
            if (!wasActive) {
                sRequestSyncFrame = true;
            }
            ensureCameraOpen();
        } else if ("stop".equalsIgnoreCase(cmd)) {
            sForceRtsp = false;
            sForceRtspUntilMs = 0L;
        } else if ("open_cam".equalsIgnoreCase(cmd)) {
            ensureCameraOpen();
        }
    }

    /**
     * Called on AvmRenderThread inside GridCameraImageReader.OnPreviewFrame.
     * Returns immediately when idle; otherwise does a fast bulk copy and
     * offloads all scaling/JPEG/H264 encoding to PassatB7AvmEncode.
     */
    public static void onCameraImage(Image image) {
        if (!sInitialized || image == null) {
            return;
        }
        long now = System.currentTimeMillis();
        boolean needRtsp = sRtspSocketActive || (sForceRtsp && now < sForceRtspUntilMs);
        boolean needMjpeg = sMjpegClients.get() > 0;
        if (!needRtsp && !needMjpeg) {
            return;
        }
        sLastFrameMs = now;
        final int targetView = sViewMode;
        boolean urgentSnap = needMjpeg && (sPendingSnapView == targetView) && (sLatestJpegView != targetView);
        if (sWorkerBusy || (!urgentSnap && (now - sLastCaptureMs < 83L))) {
            return;
        }

        int width = image.getWidth();
        int height = image.getHeight();
        if (width < 320 || height < 480) {
            return;
        }
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length < 3) {
            return;
        }

        try {
            int sliceH = height / 4;
            boolean singleSlice = (targetView >= 0 && targetView <= 3);
            int yRows = singleSlice ? sliceH : (sliceH * 4);
            int startYRow = singleSlice ? (sliceIndexForView(targetView) * sliceH) : 0;
            int uvRows = yRows / 2;
            int startUvRow = startYRow / 2;

            ByteBuffer yBuf = planes[0].getBuffer();
            ByteBuffer uBuf = planes[1].getBuffer();
            ByteBuffer vBuf = planes[2].getBuffer();
            int yRowStride = planes[0].getRowStride();
            int yPixStride = planes[0].getPixelStride();
            int uRowStride = planes[1].getRowStride();
            int uPixStride = planes[1].getPixelStride();
            int vRowStride = planes[2].getRowStride();
            int vPixStride = planes[2].getPixelStride();

            int yRowLen = Math.min(yRowStride, ((width - 1) * yPixStride) + 1);
            int uRowLen = Math.min(uRowStride, (((width / 2) - 1) * uPixStride) + 1);
            int vRowLen = Math.min(vRowStride, (((width / 2) - 1) * vPixStride) + 1);

            synchronized (WORK_LOCK) {
                if (sWorkerBusy) {
                    return;
                }
                int needY = yRows * yRowLen;
                int needU = uvRows * uRowLen;
                int needV = uvRows * vRowLen;
                if (sStageY.length < needY) {
                    sStageY = new byte[needY];
                }
                if (sStageU.length < needU) {
                    sStageU = new byte[needU];
                }
                if (sStageV.length < needV) {
                    sStageV = new byte[needV];
                }

                copyPlaneRows(yBuf, yRowStride, yRowLen, startYRow, yRows, sStageY);
                copyPlaneRows(uBuf, uRowStride, uRowLen, startUvRow, uvRows, sStageU);
                copyPlaneRows(vBuf, vRowStride, vRowLen, startUvRow, uvRows, sStageV);

                sJobWidth = width;
                sJobSliceH = sliceH;
                sJobYRowLen = yRowLen;
                sJobURowLen = uRowLen;
                sJobVRowLen = vRowLen;
                sJobYPixStride = yPixStride;
                sJobUPixStride = uPixStride;
                sJobVPixStride = vPixStride;
                sJobSingleSlice = singleSlice;
                sJobView = targetView;
                sJobNeedRtsp = needRtsp;
                sJobNeedMjpeg = needMjpeg;
                sLastCaptureMs = now;
                sWorkerBusy = true;
                sJobPending = true;
                WORK_LOCK.notifyAll();
            }
        } catch (Throwable th) {
            Log.w(TAG, "stage frame err", th);
        }
    }

    private static void copyPlaneRows(ByteBuffer buf, int rowStride, int copyLen, int startRow, int numRows, byte[] dst) {
        int lim = buf.limit();
        if (rowStride == copyLen) {
            int srcOff = startRow * rowStride;
            int total = numRows * copyLen;
            if (srcOff + total <= lim) {
                buf.position(srcOff);
                buf.get(dst, 0, total);
                return;
            }
        }
        int dstOff = 0;
        for (int r = 0; r < numRows; r++) {
            int srcOff = (startRow + r) * rowStride;
            if (srcOff >= lim) {
                break;
            }
            int avail = Math.min(copyLen, lim - srcOff);
            buf.position(srcOff);
            buf.get(dst, dstOff, avail);
            dstOff += copyLen;
        }
    }

    private static void runEncodeWorker() {
        while (true) {
            int width, sliceH, yRowLen, uRowLen, vRowLen, yPixStride, uPixStride, vPixStride, view;
            boolean singleSlice, needRtsp, needMjpeg;
            synchronized (WORK_LOCK) {
                while (!sJobPending) {
                    try {
                        WORK_LOCK.wait();
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
                sJobPending = false;
                width = sJobWidth;
                sliceH = sJobSliceH;
                yRowLen = sJobYRowLen;
                uRowLen = sJobURowLen;
                vRowLen = sJobVRowLen;
                yPixStride = sJobYPixStride;
                uPixStride = sJobUPixStride;
                vPixStride = sJobVPixStride;
                singleSlice = sJobSingleSlice;
                view = sJobView;
                needRtsp = sJobNeedRtsp;
                needMjpeg = sJobNeedMjpeg;
            }
            try {
                byte[] nv21 = buildNv21FromStage(
                        width, sliceH, yRowLen, uRowLen, vRowLen,
                        yPixStride, uPixStride, vPixStride, singleSlice);
                if (nv21 != null) {
                    if (needMjpeg) {
                        try {
                            YuvImage yuvImage = new YuvImage(nv21, 17, OUT_W, OUT_H, null);
                            sJpegBaos.reset();
                            yuvImage.compressToJpeg(new Rect(0, 0, OUT_W, OUT_H), 74, sJpegBaos);
                            byte[] jpeg = sJpegBaos.toByteArray();
                            sLatestJpeg = jpeg;
                            sLatestJpegView = view;
                            sLatestJpegSeq++;
                            synchronized (SNAP_WAIT_LOCK) {
                                SNAP_WAIT_LOCK.notifyAll();
                            }
                            for (MjpegSession s : sSessions) {
                                s.offer(jpeg);
                            }
                        } catch (Throwable th) {
                            Log.w(TAG, "MJPEG frame err", th);
                        }
                    }
                    if (needRtsp && sRtspNative != null) {
                        feedRtspNv21(nv21);
                    } else {
                        releaseCodecQuietly();
                    }
                }
            } catch (Throwable th) {
                Log.w(TAG, "encode worker err", th);
            } finally {
                synchronized (WORK_LOCK) {
                    sWorkerBusy = false;
                }
            }
        }
    }

    private static int sliceIndexForView(int viewMode) {
        switch (viewMode) {
            case 0: return 3; // front
            case 1: return 2; // right
            case 2: return 0; // rear
            case 3: return 1; // left
            default: return 3;
        }
    }

    private static byte[] buildNv21FromStage(
            int width, int sliceH,
            int yRowLen, int uRowLen, int vRowLen,
            int yPixStride, int uPixStride, int vPixStride,
            boolean singleSlice) {
        byte[] out = sReusableNv21;
        byte[] ySrc = sStageY;
        byte[] uSrc = sStageU;
        byte[] vSrc = sStageV;

        if (!singleSlice) {
            for (int q = 0; q < 4; q++) {
                int dstX = (q % 2) * 640;
                int dstY = (q / 2) * 360;
                int srcSliceStart = QUAD_SLICES[q] * sliceH;

                for (int r = 0; r < 360; r++) {
                    int srcY = srcSliceStart + ((r * sliceH) / 360);
                    int srcRowOff = srcY * yRowLen;
                    int dstRowOff = ((dstY + r) * OUT_W) + dstX;
                    for (int c = 0; c < 640; c++) {
                        int idx = srcRowOff + (((c * width) / 640) * yPixStride);
                        out[dstRowOff + c] = idx < ySrc.length ? ySrc[idx] : 0;
                    }
                }

                for (int r = 0; r < 180; r++) {
                    int srcUvY = (srcSliceStart / 2) + (((sliceH / 2) * r) / 180);
                    int dstUvOff = 921600 + (((dstY / 2) + r) * OUT_W) + dstX;
                    int vRowOff = srcUvY * vRowLen;
                    int uRowOff = srcUvY * uRowLen;
                    for (int c = 0; c < 320; c++) {
                        int srcUvX = (c * (width / 2)) / 320;
                        int vIdx = vRowOff + (srcUvX * vPixStride);
                        int uIdx = uRowOff + (srcUvX * uPixStride);
                        int pos = dstUvOff + (c * 2);
                        out[pos] = vIdx < vSrc.length ? vSrc[vIdx] : (byte) -128;
                        out[pos + 1] = uIdx < uSrc.length ? uSrc[uIdx] : (byte) -128;
                    }
                }
            }
            return out;
        }

        for (int r = 0; r < OUT_H; r++) {
            int srcY = (r * sliceH) / OUT_H;
            int srcRowOff = srcY * yRowLen;
            int dstRowOff = r * OUT_W;
            if (yPixStride == 1 && width == OUT_W && srcRowOff + OUT_W <= ySrc.length) {
                System.arraycopy(ySrc, srcRowOff, out, dstRowOff, OUT_W);
            } else {
                for (int c = 0; c < OUT_W; c++) {
                    int idx = srcRowOff + (((c * width) / OUT_W) * yPixStride);
                    out[dstRowOff + c] = idx < ySrc.length ? ySrc[idx] : 0;
                }
            }
        }
        for (int r = 0; r < 360; r++) {
            int srcUvY = ((sliceH / 2) * r) / 360;
            int dstUvOff = 921600 + (r * OUT_W);
            int vRowOff = srcUvY * vRowLen;
            int uRowOff = srcUvY * uRowLen;
            for (int c = 0; c < 640; c++) {
                int srcUvX = ((width / 2) * c) / 640;
                int vIdx = vRowOff + (srcUvX * vPixStride);
                int uIdx = uRowOff + (srcUvX * uPixStride);
                int pos = dstUvOff + (c * 2);
                out[pos] = vIdx < vSrc.length ? vSrc[vIdx] : (byte) -128;
                out[pos + 1] = uIdx < uSrc.length ? uSrc[uIdx] : (byte) -128;
            }
        }
        return out;
    }

    private static void feedRtspNv21(byte[] nv21) {
        try {
            if (sCodec == null) {
                MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", OUT_W, OUT_H);
                fmt.setInteger("color-format", 2135033992); // COLOR_FormatYUV420Flexible
                fmt.setInteger("bitrate", 1500000);
                fmt.setInteger("frame-rate", TARGET_FPS);
                fmt.setInteger("i-frame-interval", 1);
                MediaCodec codec = MediaCodec.createEncoderByType("video/avc");
                codec.configure(fmt, (Surface) null, (MediaCrypto) null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                codec.start();
                sCodec = codec;
                sFrameIndex = 0L;
                sRequestSyncFrame = false;
            } else if (sRequestSyncFrame) {
                sRequestSyncFrame = false;
                try {
                    Bundle b = new Bundle();
                    b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                    sCodec.setParameters(b);
                } catch (Throwable ignored) {
                }
            }

            int inIdx = sCodec.dequeueInputBuffer(8000L);
            if (inIdx >= 0) {
                Image inputImage = null;
                try {
                    inputImage = sCodec.getInputImage(inIdx);
                } catch (Throwable ignored) {
                }
                if (inputImage != null) {
                    writeNv21ToCodecImage(nv21, inputImage);
                } else {
                    ByteBuffer inBuf = sCodec.getInputBuffer(inIdx);
                    if (inBuf != null) {
                        inBuf.clear();
                        inBuf.put(nv21, 0, Math.min(nv21.length, inBuf.remaining()));
                    }
                }
                long pts = (sFrameIndex * 1000000L) / TARGET_FPS;
                sFrameIndex++;
                sCodec.queueInputBuffer(inIdx, 0, nv21.length, pts, 0);
            }

            int outIdx = sCodec.dequeueOutputBuffer(sCodecInfo, 8000L);
            while (outIdx >= 0) {
                ByteBuffer outBuf = sCodec.getOutputBuffer(outIdx);
                if (outBuf != null && sCodecInfo.size > 0 && sRtspNative != null) {
                    outBuf.position(sCodecInfo.offset);
                    outBuf.limit(sCodecInfo.offset + sCodecInfo.size);
                    byte[] h264 = new byte[sCodecInfo.size];
                    outBuf.get(h264);
                    sRtspNative.feedH264Data(h264);
                }
                sCodec.releaseOutputBuffer(outIdx, false);
                outIdx = sCodec.dequeueOutputBuffer(sCodecInfo, 0L);
            }
        } catch (Throwable th) {
            Log.e(TAG, "H264 encode err, resetting", th);
            releaseCodecQuietly();
        }
    }

    private static void writeNv21ToCodecImage(byte[] nv21, Image image) {
        Image.Plane[] planes = image.getPlanes();
        ByteBuffer yBuf = planes[0].getBuffer();
        int yRowStride = planes[0].getRowStride();
        for (int r = 0; r < OUT_H; r++) {
            yBuf.position(r * yRowStride);
            yBuf.put(nv21, r * OUT_W, OUT_W);
        }
        ByteBuffer uBuf = planes[1].getBuffer();
        ByteBuffer vBuf = planes[2].getBuffer();
        int uRowStride = planes[1].getRowStride();
        int uPixStride = planes[1].getPixelStride();
        int vRowStride = planes[2].getRowStride();
        int vPixStride = planes[2].getPixelStride();
        for (int r = 0; r < 360; r++) {
            int srcOff = 921600 + (r * OUT_W);
            int uRowOff = r * uRowStride;
            int vRowOff = r * vRowStride;
            for (int c = 0; c < 640; c++) {
                int pos = srcOff + (c * 2);
                byte v = nv21[pos];
                byte u = nv21[pos + 1];
                uBuf.put(uRowOff + (c * uPixStride), u);
                vBuf.put(vRowOff + (c * vPixStride), v);
            }
        }
    }

    private static void releaseCodecQuietly() {
        MediaCodec codec = sCodec;
        sCodec = null;
        if (codec != null) {
            try { codec.stop(); } catch (Throwable ignored) {}
            try { codec.release(); } catch (Throwable ignored) {}
        }
    }

    private static void runRtspClientWatcher() {
        while (true) {
            try {
                boolean active = hasEstablishedSocketOnPort("216A");
                if (active && !sRtspSocketActive) {
                    sRequestSyncFrame = true;
                    ensureCameraOpen();
                }
                sRtspSocketActive = active;
                if (!active && (!sForceRtsp || System.currentTimeMillis() >= sForceRtspUntilMs) && sMjpegClients.get() == 0) {
                    if (!sWorkerBusy) {
                        releaseCodecQuietly();
                    }
                }
                Thread.sleep(1500L);
            } catch (Throwable th) {
                try {
                    Thread.sleep(2000L);
                } catch (InterruptedException ignored) {
                    return;
                }
            }
        }
    }

    private static boolean hasEstablishedSocketOnPort(String hexPort) {
        String[] paths = {"/proc/net/tcp", "/proc/net/tcp6"};
        for (String path : paths) {
            try (BufferedReader br = new BufferedReader(new FileReader(path))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String[] cols = line.trim().split("\\s+");
                    if (cols.length >= 4 && "01".equals(cols[3])) {
                        int colon = cols[1].lastIndexOf(':');
                        if (colon > 0 && hexPort.equalsIgnoreCase(cols[1].substring(colon + 1))) {
                            return true;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static void ensureCameraOpen() {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    GridCamera cam = GridCamera.getInstance();
                    if (cam != null && cam.isOpen() == GridCamera.CameraStatus.CLOSE) {
                        cam.openCamera();
                    }
                } catch (Throwable th) {
                    Log.w(TAG, "openCamera warn", th);
                }
            }
        });
    }

    private static void setViewByName(String raw) {
        if (raw == null) {
            return;
        }
        String v = raw.trim().toLowerCase();
        if ("quad".equals(v) || "all".equals(v) || "360".equals(v) || "-1".equals(v)) {
            sViewMode = -1;
        } else if ("front".equals(v) || "0".equals(v)) {
            sViewMode = 0;
        } else if ("right".equals(v) || "1".equals(v)) {
            sViewMode = 1;
        } else if ("rear".equals(v) || "back".equals(v) || "2".equals(v)) {
            sViewMode = 2;
        } else if ("left".equals(v) || "3".equals(v)) {
            sViewMode = 3;
        }
    }

    private static String viewName(int viewMode) {
        switch (viewMode) {
            case 0: return "front";
            case 1: return "right";
            case 2: return "rear";
            case 3: return "left";
            default: return "quad";
        }
    }

    private static void runHttpServer() {
        while (true) {
            try (ServerSocket server = new ServerSocket(HTTP_PORT)) {
                server.setReuseAddress(true);
                while (true) {
                    final Socket sock = server.accept();
                    Thread t = new Thread(new Runnable() {
                        @Override
                        public void run() {
                            handleClient(sock);
                        }
                    }, "PassatB7AvmClient");
                    t.setDaemon(true);
                    t.start();
                }
            } catch (Throwable th) {
                Log.e(TAG, "HTTP server restart", th);
                try {
                    Thread.sleep(2000L);
                } catch (InterruptedException ignored) {
                    return;
                }
            }
        }
    }

    private static void handleClient(Socket socket) {
        try {
            socket.setSoTimeout(15000);
            BufferedReader br = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            String reqLine = br.readLine();
            if (reqLine == null) {
                return;
            }
            String hdrLine;
            do {
                hdrLine = br.readLine();
            } while (hdrLine != null && !hdrLine.isEmpty());

            String[] parts = reqLine.split(" ");
            String target = parts.length > 1 ? parts[1] : "/";
            int qIdx = target.indexOf('?');
            String path = qIdx >= 0 ? target.substring(0, qIdx) : target;
            String query = qIdx >= 0 ? target.substring(qIdx + 1) : "";

            String viewParam = getQueryParam(query, "view");
            if (TextUtils.isEmpty(viewParam)) {
                viewParam = getQueryParam(query, "mode");
            }
            if (!TextUtils.isEmpty(viewParam)) {
                setViewByName(viewParam);
            }

            BufferedOutputStream out = new BufferedOutputStream(socket.getOutputStream());

            if ("/stream.mjpeg".equals(path)) {
                ensureCameraOpen();
                socket.setSoTimeout(0);
                out.write(("HTTP/1.1 200 OK\r\n"
                        + "Cache-Control: no-cache, private\r\n"
                        + "Pragma: no-cache\r\n"
                        + "Access-Control-Allow-Origin: *\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: multipart/x-mixed-replace; boundary=--pb7frame\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();

                MjpegSession session = new MjpegSession();
                sMjpegClients.incrementAndGet();
                sSessions.add(session);
                try {
                    if (sLatestJpeg != null && sLatestJpegView == sViewMode) {
                        session.offer(sLatestJpeg);
                    }
                    while (!socket.isClosed()) {
                        byte[] frame = session.take(3000L);
                        if (frame != null) {
                            out.write(("--pb7frame\r\nContent-Type: image/jpeg\r\nContent-Length: "
                                    + frame.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            out.write(frame);
                            out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                            out.flush();
                        }
                    }
                } finally {
                    sSessions.remove(session);
                    sMjpegClients.decrementAndGet();
                }
                return;
            }

            if ("/snap.jpg".equals(path)) {
                ensureCameraOpen();
                final int wantView = sViewMode;
                final long startSeq = sLatestJpegSeq;
                sPendingSnapView = wantView;
                sMjpegClients.incrementAndGet();
                try {
                    long deadline = System.currentTimeMillis() + 1500L;
                    synchronized (SNAP_WAIT_LOCK) {
                        while (System.currentTimeMillis() < deadline) {
                            boolean haveValidView = (sLatestJpeg != null && sLatestJpegView == wantView);
                            boolean freshEnough = (sLatestJpegSeq != startSeq) || ((System.currentTimeMillis() - sLastFrameMs) < 250L);
                            if (haveValidView && freshEnough) {
                                break;
                            }
                            long rem = deadline - System.currentTimeMillis();
                            if (rem <= 0L) {
                                break;
                            }
                            SNAP_WAIT_LOCK.wait(Math.min(80L, rem));
                        }
                    }
                } finally {
                    sMjpegClients.decrementAndGet();
                    if (sPendingSnapView == wantView) {
                        sPendingSnapView = -99;
                    }
                }
                byte[] jpeg = sLatestJpeg;
                if (jpeg == null || (sLatestJpegView != wantView && System.currentTimeMillis() - sLastFrameMs > 2000L)) {
                    sendText(out, 503, "application/json",
                            "{\"error\":\"No active AVM camera frame (turn ACC ON or open 360)\"}");
                } else {
                    out.write(("HTTP/1.1 200 OK\r\n"
                            + "Content-Type: image/jpeg\r\n"
                            + "Content-Length: " + jpeg.length + "\r\n"
                            + "Cache-Control: no-store\r\n"
                            + "Access-Control-Allow-Origin: *\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(jpeg);
                    out.flush();
                }
                return;
            }

            if ("/rtsp/start".equals(path)) {
                sForceRtsp = true;
                sForceRtspUntilMs = System.currentTimeMillis() + 300_000L;
                sRequestSyncFrame = true;
                ensureCameraOpen();
                sendText(out, 200, "application/json", buildStatusJson());
                return;
            }

            if ("/rtsp/stop".equals(path)) {
                sForceRtsp = false;
                sForceRtspUntilMs = 0L;
                sendText(out, 200, "application/json", buildStatusJson());
                return;
            }

            if ("/view".equals(path) || "/status".equals(path)) {
                sendText(out, 200, "application/json", buildStatusJson());
                return;
            }

            if ("/dvr/list".equals(path)) {
                sendText(out, 200, "application/json", listDvrFilesJson());
                return;
            }

            if ("/dvr/file".equals(path)) {
                String dvrPath = URLDecoder.decode(getQueryParam(query, "path"), "UTF-8");
                File f = resolveSafeDvrFile(dvrPath);
                if (f != null && f.isFile()) {
                    String mime = dvrPath.endsWith(".jpg") ? "image/jpeg" : "video/mp2t";
                    out.write(("HTTP/1.1 200 OK\r\n"
                            + "Content-Type: " + mime + "\r\n"
                            + "Content-Length: " + f.length() + "\r\n"
                            + "Content-Disposition: attachment; filename=\"" + f.getName() + "\"\r\n"
                            + "Access-Control-Allow-Origin: *\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    byte[] buf = new byte[16384];
                    try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(f))) {
                        int n;
                        while ((n = bis.read(buf)) > 0) {
                            out.write(buf, 0, n);
                        }
                    }
                    out.flush();
                } else {
                    sendText(out, 404, "application/json", "{\"error\":\"Not found\"}");
                }
                return;
            }

            sendText(out, 200, "application/json", buildStatusJson());
        } catch (Throwable ignored) {
        } finally {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static String buildStatusJson() {
        try {
            JSONObject o = new JSONObject();
            String ip = getBestIp();
            o.put("rtspUrl", "rtsp://" + ip + ":" + RTSP_PORT + "/ivicar");
            o.put("mjpegUrl", "http://" + ip + ":" + HTTP_PORT + "/stream.mjpeg");
            o.put("snapUrl", "http://" + ip + ":" + HTTP_PORT + "/snap.jpg");
            o.put("view", viewName(sViewMode));
            o.put("rtspActive", sRtspSocketActive || sForceRtsp);
            o.put("mjpegClients", sMjpegClients.get());
            o.put("lastFrameAgeMs", sLastFrameMs == 0L ? -1L : System.currentTimeMillis() - sLastFrameMs);
            o.put("dvrDir", RecordPathHelper.getDVRDir());
            return o.toString();
        } catch (Throwable th) {
            return "{}";
        }
    }

    private static String listDvrFilesJson() {
        JSONArray arr = new JSONArray();
        List<File> files = new ArrayList<>();
        String[] dirs = {
                RecordPathHelper.getDVRDir(),
                RecordPathHelper.getMonitorRecordDir(),
                RecordPathHelper.getRecordStorage() + "/ivicar/picture"
        };
        for (String d : dirs) {
            if (d != null) {
                collectFiles(new File(d), files, 0);
            }
        }
        Collections.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        int limit = Math.min(40, files.size());
        for (int i = 0; i < limit; i++) {
            File f = files.get(i);
            try {
                JSONObject o = new JSONObject();
                o.put("name", f.getName());
                o.put("path", f.getAbsolutePath());
                o.put("size", f.length());
                o.put("mtime", f.lastModified());
                arr.put(o);
            } catch (Throwable ignored) {
            }
        }
        return arr.toString();
    }

    private static void collectFiles(File dir, List<File> out, int depth) {
        if (depth > 3 || !dir.isDirectory()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File f : children) {
            if (f.isDirectory()) {
                collectFiles(f, out, depth + 1);
            } else if (f.isFile() && f.length() > 1024L && !"tmp.ts".equals(f.getName())) {
                out.add(f);
            }
        }
    }

    private static File resolveSafeDvrFile(String rawPath) {
        if (TextUtils.isEmpty(rawPath)) {
            return null;
        }
        try {
            File cand = new File(rawPath).getCanonicalFile();
            String root = new File(RecordPathHelper.getRecordStorage() + "/ivicar").getCanonicalPath();
            if (cand.getPath().startsWith(root)) {
                return cand;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String getQueryParam(String query, String key) {
        if (TextUtils.isEmpty(query)) {
            return "";
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                return pair.substring(eq + 1);
            }
        }
        return "";
    }

    private static void sendText(OutputStream out, int code, String contentType, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + code + (code == 200 ? " OK" : " Error")
                + "\r\nContent-Type: " + contentType + "; charset=utf-8"
                + "\r\nContent-Length: " + bytes.length
                + "\r\nAccess-Control-Allow-Origin: *"
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static String getBestIp() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            String fallback = "192.168.43.1";
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface nif = ifaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    String ip = addrs.nextElement().getHostAddress();
                    if (ip != null && !ip.contains(":") && !ip.startsWith("127.")) {
                        if (ip.startsWith("100.") || nif.getName().contains("tun")) {
                            return ip;
                        }
                        fallback = ip;
                    }
                }
            }
            return fallback;
        } catch (Throwable th) {
            return "192.168.43.1";
        }
    }

    private static final class MjpegSession {
        private final Object lock = new Object();
        private byte[] latest;

        void offer(byte[] jpeg) {
            synchronized (lock) {
                latest = jpeg;
                lock.notifyAll();
            }
        }

        byte[] take(long timeoutMs) throws InterruptedException {
            synchronized (lock) {
                if (latest == null) {
                    lock.wait(timeoutMs);
                }
                byte[] res = latest;
                latest = null;
                return res;
            }
        }
    }
}
