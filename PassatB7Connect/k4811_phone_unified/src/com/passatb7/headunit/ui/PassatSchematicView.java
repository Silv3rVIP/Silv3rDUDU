package com.passatb7.headunit.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import com.passatb7.headunit.CarTelemetry;
import com.passatb7.headunit.UiKit;
import java.io.InputStream;

/**
 * Top-down VW Passat B7 vehicle schematic rendering live door/trunk/hood mask,
 * 8-zone PDC proximity radar arcs, headlight beam cones, and steering wheel angle.
 */
public final class PassatSchematicView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dstRect = new RectF();
    private final RectF arcRect = new RectF();

    private Bitmap carClosed;
    private Bitmap carOpen;
    private int doorMask = 0;
    private int steerDeg = 0;
    private boolean lowBeam = false;
    private boolean highBeam = false;
    private byte rFl = -1, rFml = -1, rFmr = -1, rFr = -1;
    private byte rBl = -1, rBml = -1, rBmr = -1, rBr = -1;

    public PassatSchematicView(Context ctx) {
        super(ctx);
        carClosed = loadAsset(ctx, "car/car_top.png");
        carOpen = loadAsset(ctx, "car/car_top_open.png");
    }

    private static Bitmap loadAsset(Context ctx, String path) {
        try (InputStream is = ctx.getAssets().open(path)) {
            return BitmapFactory.decodeStream(is);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public void update(CarTelemetry t) {
        if (t == null) return;
        boolean changed = doorMask != t.doorMask
                || Math.abs(steerDeg - t.canSteerDeg) >= 3
                || lowBeam != t.canLowBeam
                || highBeam != t.canHighBeam
                || rFl != t.canRadarFl || rFml != t.canRadarFml
                || rFmr != t.canRadarFmr || rFr != t.canRadarFr
                || rBl != t.canRadarBl || rBml != t.canRadarBml
                || rBmr != t.canRadarBmr || rBr != t.canRadarBr;
        if (!changed) return;
        doorMask = t.doorMask;
        steerDeg = t.canSteerDeg;
        lowBeam = t.canLowBeam;
        highBeam = t.canHighBeam;
        rFl = t.canRadarFl; rFml = t.canRadarFml; rFmr = t.canRadarFmr; rFr = t.canRadarFr;
        rBl = t.canRadarBl; rBml = t.canRadarBml; rBmr = t.canRadarBmr; rBr = t.canRadarBr;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float padY = UiKit.dp(getContext(), 20);
        float availH = Math.max(40f, h - padY * 2f);
        float carW = Math.min(w * 0.56f, availH * 0.52f);
        float carH = availH * 0.88f;
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        dstRect.set(cx - carW * 0.5f, cy - carH * 0.5f, cx + carW * 0.5f, cy + carH * 0.5f);

        // Subtle radar halo
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        paint.setColor(0x2838BDF8);
        canvas.drawCircle(cx, cy, Math.min(w, h) * 0.44f, paint);

        // Headlight beams when active
        if (lowBeam || highBeam) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(highBeam ? 0x3360A5FA : 0x26FDE68A);
            float beamH = UiKit.dp(getContext(), highBeam ? 24 : 16);
            arcRect.set(dstRect.left - 8f, dstRect.top - beamH, dstRect.right + 8f, dstRect.top + 8f);
            canvas.drawArc(arcRect, 200f, 140f, true, paint);
        }

        // Car silhouette
        Bitmap bmp = (doorMask != 0 && carOpen != null) ? carOpen : carClosed;
        if (bmp != null) {
            float aspect = (float) bmp.getWidth() / Math.max(1f, bmp.getHeight());
            float drawH = carH;
            float drawW = drawH * aspect;
            if (drawW > w * 0.72f) {
                drawW = w * 0.72f;
                drawH = drawW / aspect;
            }
            dstRect.set(cx - drawW * 0.5f, cy - drawH * 0.5f, cx + drawW * 0.5f, cy + drawH * 0.5f);
            canvas.drawBitmap(bmp, null, dstRect, null);
        } else {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFF1F2B3D);
            canvas.drawRoundRect(dstRect, 18f, 18f, paint);
        }

        // Door / Trunk / Hood highlights
        if (doorMask != 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xDDEE4444);
            float r = UiKit.dp(getContext(), 6);
            if ((doorMask & 1) != 0) canvas.drawCircle(dstRect.left + 4f, cy - carH * 0.14f, r, paint);
            if ((doorMask & 2) != 0) canvas.drawCircle(dstRect.right - 4f, cy - carH * 0.14f, r, paint);
            if ((doorMask & 4) != 0) canvas.drawCircle(dstRect.left + 4f, cy + carH * 0.14f, r, paint);
            if ((doorMask & 8) != 0) canvas.drawCircle(dstRect.right - 4f, cy + carH * 0.14f, r, paint);
            if ((doorMask & 16) != 0) canvas.drawCircle(cx, dstRect.bottom - 2f, r, paint);
            if ((doorMask & 32) != 0) canvas.drawCircle(cx, dstRect.top + 2f, r, paint);
        }

        // 8-Zone PDC Radar arcs (front & rear)
        drawRadarArcs(canvas, cx, dstRect.top - 4f, carW, true, new byte[]{rFl, rFml, rFmr, rFr});
        drawRadarArcs(canvas, cx, dstRect.bottom + 4f, carW, false, new byte[]{rBl, rBml, rBmr, rBr});

        // Subtle steering angle indicator at bottom corner
        if (Math.abs(steerDeg) >= 8) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiKit.ACCENT_CYAN);
            paint.setTextSize(UiKit.dp(getContext(), 10));
            paint.setTextAlign(Paint.Align.CENTER);
            String dir = steerDeg < 0 ? ("↶ " + Math.abs(steerDeg) + "°") : (steerDeg + "° ↷");
            canvas.drawText(dir, cx, h - UiKit.dp(getContext(), 4), paint);
        }
    }

    private void drawRadarArcs(Canvas canvas, float cx, float edgeY, float carW, boolean isFront, byte[] zones) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(UiKit.dp(getContext(), 3));
        float spanW = carW * 1.18f;
        float zoneW = spanW / 4f;
        float startX = cx - spanW * 0.5f;
        float offset = isFront ? -UiKit.dp(getContext(), 10) : UiKit.dp(getContext(), 10);

        for (int i = 0; i < 4; i++) {
            int lvl = zones[i];
            if (lvl <= 0 || lvl > 15) continue;
            paint.setColor(lvl <= 2 ? UiKit.ACCENT_RED : (lvl <= 5 ? UiKit.ACCENT_AMBER : UiKit.ACCENT_GREEN));
            float x1 = startX + i * zoneW + 3f;
            float x2 = x1 + zoneW - 6f;
            canvas.drawLine(x1, edgeY + offset, x2, edgeY + offset, paint);
        }
    }
}
