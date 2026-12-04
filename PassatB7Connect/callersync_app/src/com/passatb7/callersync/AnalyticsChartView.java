package com.passatb7.callersync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Stacked dark-mode bar chart comparing Drive Liters (Green) vs Idle Liters (Amber) per Day/Month.
 */
public final class AnalyticsChartView extends View {
    private JSONArray items = new JSONArray();
    private final Paint pGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pDrive = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pIdle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pVal = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float density = 1f;

    public AnalyticsChartView(Context ctx) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        pGrid.setColor(0xFF1F2D42);
        pGrid.setStrokeWidth(1f * density);
        pDrive.setColor(0xFF10B981);
        pIdle.setColor(0xFFF59E0B);
        pTxt.setColor(0xFF94A3B8);
        pTxt.setTextSize(9f * density);
        pTxt.setTextAlign(Paint.Align.CENTER);
        pVal.setColor(Color.WHITE);
        pVal.setTextSize(9f * density);
        pVal.setTextAlign(Paint.Align.CENTER);
    }

    public void setData(JSONArray arr) {
        this.items = arr == null ? new JSONArray() : arr;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(w, Math.round(180 * density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float padL = 14f * density;
        float padR = 14f * density;
        float padT = 22f * density;
        float padB = 26f * density;

        canvas.drawColor(0xFF0A0F18);
        if (items.length() == 0) {
            pTxt.setTextSize(12f * density);
            canvas.drawText("No trip analytics yet — record trips to see Drive vs Idle bars", w / 2f, h / 2f, pTxt);
            return;
        }
        pTxt.setTextSize(9f * density);

        double maxL = 0.5;
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o != null) {
                double tot = o.optDouble("driveFuelL", 0.0) + o.optDouble("idleFuelL", 0.0);
                if (tot > maxL) maxL = tot;
            }
        }
        maxL *= 1.15;

        float chartW = w - padL - padR;
        float chartH = h - padT - padB;
        canvas.drawLine(padL, padT + chartH, w - padR, padT + chartH, pGrid);
        canvas.drawLine(padL, padT + chartH * 0.5f, w - padR, padT + chartH * 0.5f, pGrid);

        int n = items.length();
        float slotW = chartW / Math.max(1, n);
        float barW = Math.min(28f * density, slotW * 0.62f);

        for (int i = 0; i < n; i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            double dL = Math.max(0.0, o.optDouble("driveFuelL", 0.0));
            double iL = Math.max(0.0, o.optDouble("idleFuelL", 0.0));
            double tot = dL + iL;
            float cx = padL + slotW * (i + 0.5f);
            float left = cx - barW / 2f;
            float base = padT + chartH;

            float dH = (float) ((dL / maxL) * chartH);
            float iH = (float) ((iL / maxL) * chartH);

            if (dH > 0.5f) {
                canvas.drawRect(new RectF(left, base - dH, left + barW, base), pDrive);
            }
            if (iH > 0.5f) {
                canvas.drawRect(new RectF(left, base - dH - iH, left + barW, base - dH), pIdle);
            }
            canvas.drawText(String.format(java.util.Locale.US, "%.1f", tot), cx, base - dH - iH - 4f * density, pVal);
            String lbl = o.optString("label", "");
            if (lbl.length() > 5) lbl = lbl.substring(lbl.length() - 5);
            canvas.drawText(lbl, cx, h - 7f * density, pTxt);
        }
    }
}
