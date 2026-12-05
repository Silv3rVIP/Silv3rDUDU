package com.passatb7.callersync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;
import java.util.Locale;

/** VW Passat B7 2.0 TDI 130kW DQ250 Cockpit Gauge (Speed, RPM arc, Gear + Ratio & Fuel). */
public final class SpeedGaugeView extends View {
    private float speedKmh = 0f;
    private float maxSpeedKmh = 0f;
    private int rpm = -1;
    private String gearText = "P";
    private String extraBadge = "2.0 TDI 130kW · DQ250 DSG";
    private boolean online = false;

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint speedArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rpmArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint speedTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF outerRect = new RectF();
    private final RectF innerRect = new RectF();

    public SpeedGaugeView(Context context) {
        super(context);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(0xFF162235);

        speedArcPaint.setStyle(Paint.Style.STROKE);
        speedArcPaint.setStrokeCap(Paint.Cap.ROUND);

        rpmArcPaint.setStyle(Paint.Style.STROKE);
        rpmArcPaint.setStrokeCap(Paint.Cap.ROUND);

        speedTextPaint.setColor(Color.WHITE);
        speedTextPaint.setTextAlign(Paint.Align.CENTER);
        speedTextPaint.setTypeface(Typeface.DEFAULT_BOLD);

        unitTextPaint.setColor(0xFF94A3B8);
        unitTextPaint.setTextAlign(Paint.Align.CENTER);
        unitTextPaint.setTypeface(Typeface.DEFAULT_BOLD);

        subTextPaint.setColor(0xFF38BDF8);
        subTextPaint.setTextAlign(Paint.Align.CENTER);
        subTextPaint.setTypeface(Typeface.DEFAULT_BOLD);

        badgePaint.setColor(0xFF1E3A8A);
    }

    public void update(float speed, float maxSpeed, int rpmVal, String gear, String subBadge, boolean isOnline) {
        this.speedKmh = Math.max(0f, speed);
        this.maxSpeedKmh = Math.max(0f, maxSpeed);
        this.rpm = rpmVal;
        this.gearText = (gear == null || gear.isEmpty()) ? "P" : gear;
        this.extraBadge = (subBadge == null || subBadge.isEmpty()) ? "2.0 TDI 130kW · DQ250" : subBadge;
        this.online = isOnline;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = Math.round(248 * getResources().getDisplayMetrics().density);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float cx = w * 0.5f;
        float cy = h * 0.52f;
        float rOuter = Math.min(w * 0.40f, h * 0.44f);
        float strokeOuter = rOuter * 0.145f;
        float rInner = rOuter - strokeOuter * 1.42f;
        float strokeInner = strokeOuter * 0.55f;

        outerRect.set(cx - rOuter, cy - rOuter, cx + rOuter, cy + rOuter);
        innerRect.set(cx - rInner, cy - rInner, cx + rInner, cy + rInner);

        trackPaint.setStrokeWidth(strokeOuter);
        canvas.drawArc(outerRect, 135f, 270f, false, trackPaint);

        float spdFrac = Math.min(1f, speedKmh / 240f);
        speedArcPaint.setStrokeWidth(strokeOuter);
        speedArcPaint.setShader(new SweepGradient(cx, cy,
                new int[]{0xFF38BDF8, 0xFF2563EB, 0xFF10B981, 0xFFF59E0B, 0xFFEF4444}, null));
        if (spdFrac > 0.005f) {
            canvas.drawArc(outerRect, 135f, 270f * spdFrac, false, speedArcPaint);
        }

        // TDI Diesel RPM Arc (redline at 5000 RPM)
        trackPaint.setStrokeWidth(strokeInner);
        canvas.drawArc(innerRect, 135f, 270f, false, trackPaint);
        int rpmColor = 0xFF38BDF8;
        if (rpm > 0) {
            float rpmFrac = Math.min(1f, rpm / 5200f);
            rpmColor = rpm > 4000 ? 0xFFEF4444
                    : (rpm > 2300 ? 0xFFF59E0B
                    : (rpm >= 1400 ? 0xFF10B981 : 0xFF38BDF8));
            rpmArcPaint.setStrokeWidth(strokeInner);
            rpmArcPaint.setColor(rpmColor);
            canvas.drawArc(innerRect, 135f, 270f * rpmFrac, false, rpmArcPaint);
        }

        speedTextPaint.setTextSize(rOuter * 0.66f);
        speedTextPaint.setColor(online ? 0xFFF8FAFC : 0xFF64748B);
        canvas.drawText(String.format(Locale.US, "%.0f", speedKmh), cx, cy + rOuter * 0.14f, speedTextPaint);

        unitTextPaint.setTextSize(rOuter * 0.155f);
        unitTextPaint.setColor(0xFF94A3B8);
        canvas.drawText("km/h", cx, cy + rOuter * 0.34f, unitTextPaint);

        subTextPaint.setTextSize(rOuter * 0.165f);
        subTextPaint.setColor(rpm >= 0 ? rpmColor : 0xFF94A3B8);
        String rpmStr = (rpm >= 0) ? String.format(Locale.US, "%,d RPM", rpm) : ("MAX " + String.format(Locale.US, "%.0f km/h", maxSpeedKmh));
        canvas.drawText(rpmStr, cx, cy - rOuter * 0.25f, subTextPaint);

        float bw = rOuter * 1.32f;
        float bh = rOuter * 0.32f;
        RectF pill = new RectF(cx - bw * 0.5f, cy + rOuter * 0.54f, cx + bw * 0.5f, cy + rOuter * 0.54f + bh);
        badgePaint.setColor(online ? 0xFF172554 : 0xFF131C2B);
        canvas.drawRoundRect(pill, bh * 0.5f, bh * 0.5f, badgePaint);
        unitTextPaint.setColor(online ? 0xFFF8FAFC : 0xFF94A3B8);
        unitTextPaint.setTextSize(bh * 0.45f);
        canvas.drawText(gearText + "  ·  " + extraBadge, cx, pill.centerY() + bh * 0.16f, unitTextPaint);
        unitTextPaint.setColor(0xFF94A3B8);
    }
}
