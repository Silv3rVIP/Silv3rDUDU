package com.passatb7.callersync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** Clean dark-glass bar chart displaying Tank-to-Tank fuel consumption (L/100km). */
public final class FuelChartView extends View {
    private final List<Float> values = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public FuelChartView(Context ctx) {
        super(ctx);
        gridPaint.setColor(0xFF1F2D42);
        gridPaint.setStrokeWidth(2f);
        textPaint.setColor(0xFF94A3B8);
        textPaint.setTextSize(26f);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.DEFAULT_BOLD);
    }

    public void setRefuels(JSONArray refuels) {
        values.clear();
        labels.clear();
        if (refuels != null) {
            // Take up to last 10 fill-ups chronologically
            for (int i = refuels.length() - 1; i >= 0; i--) {
                JSONObject r = refuels.optJSONObject(i);
                if (r == null) continue;
                float l100 = (float) r.optDouble("calcL100", 0.0);
                if (l100 > 1.0f && l100 < 25.0f) {
                    values.add(l100);
                    labels.add(String.format(java.util.Locale.US, "%.1f", l100));
                }
            }
            while (values.size() > 10) {
                values.remove(0);
                labels.remove(0);
            }
        }
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec),
                Math.round(130 * getResources().getDisplayMetrics().density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float padBottom = 32f;
        float padTop = 30f;
        canvas.drawLine(12f, h - padBottom, w - 12f, h - padBottom, gridPaint);

        if (values.isEmpty()) {
            textPaint.setColor(0xFF64748B);
            canvas.drawText("Log 2+ refuels with odometer to chart L/100km", w * 0.5f, h * 0.55f, textPaint);
            return;
        }

        float maxV = 8f;
        for (float v : values) if (v > maxV) maxV = v;
        maxV *= 1.15f;

        int count = values.size();
        float slot = (w - 24f) / Math.max(count, 1);
        float barW = Math.min(slot * 0.58f, 68f);

        for (int i = 0; i < count; i++) {
            float v = values.get(i);
            float cx = 12f + slot * i + slot * 0.5f;
            float barH = ((h - padBottom - padTop) * v) / maxV;
            float top = (h - padBottom) - barH;
            barPaint.setColor(v <= 6.2f ? 0xFF10B981 : (v <= 8.2f ? 0xFF38BDF8 : 0xFFF59E0B));
            canvas.drawRoundRect(new RectF(cx - barW * 0.5f, top, cx + barW * 0.5f, h - padBottom), 10f, 10f, barPaint);

            textPaint.setColor(Color.WHITE);
            canvas.drawText(labels.get(i), cx, top - 8f, textPaint);
        }
    }
}
