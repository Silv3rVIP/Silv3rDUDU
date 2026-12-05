package com.passatb7.headunit.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Lightweight Canvas linear meter for RPM, Boost, Tank Level, and DPF Thermal Zones. */
public final class GaugeBarView extends View {
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private float fraction = 0f;
    private float markerFraction = -1f;
    private int fillColor = 0xFF38BDF8;
    private int trackColor = 0xFF1F2B3D;
    private int markerColor = 0xFFF59E0B;

    public GaugeBarView(Context ctx) {
        super(ctx);
        trackPaint.setStyle(Paint.Style.FILL);
        fillPaint.setStyle(Paint.Style.FILL);
        markerPaint.setStyle(Paint.Style.FILL);
    }

    public void setColors(int track, int fill, int marker) {
        this.trackColor = track;
        this.fillColor = fill;
        this.markerColor = marker;
        invalidate();
    }

    public void setProgress(float fraction, int fillColor, float markerFraction) {
        float clamped = Math.max(0f, Math.min(1f, fraction));
        if (Math.abs(clamped - this.fraction) < 0.005f
                && this.fillColor == fillColor
                && Math.abs(markerFraction - this.markerFraction) < 0.005f) {
            return;
        }
        this.fraction = clamped;
        this.fillColor = fillColor;
        this.markerFraction = markerFraction;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float r = h * 0.5f;

        trackPaint.setColor(trackColor);
        rect.set(0f, 0f, w, h);
        canvas.drawRoundRect(rect, r, r, trackPaint);

        if (fraction > 0.005f) {
            float fw = Math.max(h, w * fraction);
            fillPaint.setColor(fillColor);
            rect.set(0f, 0f, Math.min(w, fw), h);
            canvas.drawRoundRect(rect, r, r, fillPaint);
        }

        if (markerFraction > 0f && markerFraction < 1f) {
            float mx = w * markerFraction;
            markerPaint.setColor(markerColor);
            canvas.drawRect(mx - 2f, 0f, mx + 2f, h, markerPaint);
        }
    }
}
