package com.passatb7.callersync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/**
 * Live 4-Channel Sensor Oscilloscope for Passat B7 2.0 TDI:
 * - Cyan: Turbo Boost (bar x 50, 0..2.0 bar)
 * - Green: RPM (RPM / 50, 0..5000 rpm)
 * - Amber: Coolant / EGT (°C, scaled 0..100 or EGT/8)
 * - Pink: Common-Rail Pressure (bar / 20, 0..2000 bar)
 */
public final class OscilloscopeView extends View {
    private static final int MAX_PTS = 90;
    private final List<Float> boost = new ArrayList<>();
    private final List<Float> rpm = new ArrayList<>();
    private final List<Float> temp = new ArrayList<>();
    private final List<Float> rail = new ArrayList<>();

    private final Paint pGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBoost = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRpm = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTemp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    public OscilloscopeView(Context ctx) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        pGrid.setColor(0xFF1E293B); pGrid.setStrokeWidth(1f * density);
        initLine(pBoost, 0xFF38BDF8);
        initLine(pRpm, 0xFF10B981);
        initLine(pTemp, 0xFFF59E0B);
        initLine(pRail, 0xFFF472B6);
        pTxt.setColor(0xFFE2E8F0);
        pTxt.setTextSize(10f * density);
    }

    private void initLine(Paint p, int color) {
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.2f * density);
    }

    public synchronized void addSample(float boostBar, int rpmVal, float tempC, float railBar) {
        append(boost, Math.max(0f, Math.min(1f, boostBar / 2.0f)));
        append(rpm, Math.max(0f, Math.min(1f, rpmVal / 5000f)));
        append(temp, Math.max(0f, Math.min(1f, Math.max(0f, tempC) / (tempC > 130f ? 800f : 120f))));
        append(rail, Math.max(0f, Math.min(1f, Math.max(0f, railBar) / 2000f)));
        invalidate();
    }

    private static void append(List<Float> list, float v) {
        list.add(v);
        if (list.size() > MAX_PTS) list.remove(0);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension(MeasureSpec.getSize(wSpec), Math.round(210 * density));
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        canvas.drawColor(0xFF0A0F18);
        for (int i = 1; i <= 3; i++) {
            float y = (h - 24f * density) * (i / 4f) + 18f * density;
            canvas.drawLine(0, y, w, y, pGrid);
        }
        canvas.drawText("Boost (Cyan) · RPM (Green) · Temp (Amber) · Rail (Pink)", 10f * density, 14f * density, pTxt);
        drawSeries(canvas, boost, pBoost, w, h);
        drawSeries(canvas, rpm, pRpm, w, h);
        drawSeries(canvas, temp, pTemp, w, h);
        drawSeries(canvas, rail, pRail, w, h);
    }

    private void drawSeries(Canvas canvas, List<Float> data, Paint paint, float w, float h) {
        if (data.size() < 2) return;
        float top = 22f * density;
        float plotH = h - top - 8f * density;
        Path path = new Path();
        for (int i = 0; i < data.size(); i++) {
            float x = (i / (float) (MAX_PTS - 1)) * (w - 12f * density) + 6f * density;
            float y = top + plotH * (1f - data.get(i));
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        canvas.drawPath(path, paint);
    }
}
