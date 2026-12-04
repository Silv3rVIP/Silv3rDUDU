package com.passatb7.callersync;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;

/** Renders GPS Altitude Slope Profile (Blue Fill) + Speed Trace (Amber) for a recorded trip. */
public final class ElevationChartView extends View {
    private JSONArray pts = new JSONArray();
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pAlt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSpd = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    public ElevationChartView(Context ctx) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        pFill.setColor(0x4438BDF8);
        pFill.setStyle(Paint.Style.FILL);
        pAlt.setColor(0xFF38BDF8);
        pAlt.setStyle(Paint.Style.STROKE);
        pAlt.setStrokeWidth(2.2f * density);
        pSpd.setColor(0xFFF59E0B);
        pSpd.setStyle(Paint.Style.STROKE);
        pSpd.setStrokeWidth(1.6f * density);
        pTxt.setColor(0xFFE2E8F0);
        pTxt.setTextSize(10f * density);
    }

    public void setPoints(JSONArray pts) {
        this.pts = pts == null ? new JSONArray() : pts;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension(MeasureSpec.getSize(wSpec), Math.round(185 * density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        canvas.drawColor(0xFF0A0F18);
        if (pts.length() < 2) {
            canvas.drawText("No altitude data in trip", 16f * density, h / 2f, pTxt);
            return;
        }
        double minA = 99999, maxA = -99999;
        float maxS = 20f;
        for (int i = 0; i < pts.length(); i++) {
            JSONObject o = pts.optJSONObject(i);
            if (o == null) continue;
            double a = o.optDouble("alt", 0.0);
            float s = (float) o.optDouble("speed", 0.0);
            if (a != 0.0) {
                if (a < minA) minA = a;
                if (a > maxA) maxA = a;
            }
            if (s > maxS) maxS = s;
        }
        if (minA > maxA) { minA = 0; maxA = 100; }
        double spanA = Math.max(10.0, maxA - minA);
        float top = 24f * density;
        float bot = h - 14f * density;
        float plotH = bot - top;

        Path pLine = new Path();
        Path pPoly = new Path();
        Path pSpdLine = new Path();
        for (int i = 0; i < pts.length(); i++) {
            JSONObject o = pts.optJSONObject(i);
            if (o == null) continue;
            float x = (i / (float) (pts.length() - 1)) * (w - 16f * density) + 8f * density;
            double a = o.optDouble("alt", minA);
            float yA = bot - (float) (((a - minA) / spanA) * plotH);
            float yS = bot - ((float) o.optDouble("speed", 0.0) / maxS) * plotH;
            if (i == 0) {
                pLine.moveTo(x, yA);
                pPoly.moveTo(x, bot);
                pPoly.lineTo(x, yA);
                pSpdLine.moveTo(x, yS);
            } else {
                pLine.lineTo(x, yA);
                pPoly.lineTo(x, yA);
                pSpdLine.lineTo(x, yS);
            }
            if (i == pts.length() - 1) pPoly.lineTo(x, bot);
        }
        pPoly.close();
        canvas.drawPath(pPoly, pFill);
        canvas.drawPath(pLine, pAlt);
        canvas.drawPath(pSpdLine, pSpd);
        canvas.drawText(String.format(java.util.Locale.US,
                "Altitude %.0f–%.0f m (Blue)  |  Max Speed %.0f km/h (Amber)", minA, maxA, maxS),
                10f * density, 15f * density, pTxt);
    }
}
