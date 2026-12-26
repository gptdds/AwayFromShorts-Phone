package com.afs.guard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/**
 * 赦免卡使用次数柱状图：周 / 月 / 年 / 总计。
 *
 * <p>四根柱子共用从 0 起算的线性刻度，柱顶上方固定一行数字，底部是周期名；
 * 不截断 y 轴，总计很大时仍然如实反映周/月/年在全部使用中的占比。
 * 颜色固定适配赦免卡的绿色卡面，深浅主题下都保持深绿高对比。</p>
 */
final class PardonChartView extends View {
    private static final int INK = 0xFF123F2D;
    private static final int LABEL = 0xFF24583F;
    private static final int PANEL = 0x33FFFFFF;
    private static final int PANEL_LINE = 0x33123F2D;
    private static final int GRID = 0x23123F2D;
    private static final int BASELINE = 0x40123F2D;
    private static final int TRACK = 0x24123F2D;

    private final int[] counts = new int[4];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private LinearGradient barShader;
    private float shaderTop = Float.NaN;
    private float shaderBottom = Float.NaN;

    PardonChartView(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        updateDescription();
    }

    void setCounts(int week, int month, int year, int total) {
        int w = Math.max(0, week);
        int m = Math.max(0, month);
        int y = Math.max(0, year);
        int t = Math.max(0, total);
        if (counts[0] == w && counts[1] == m && counts[2] == y && counts[3] == t) return;
        counts[0] = w;
        counts[1] = m;
        counts[2] = y;
        counts[3] = t;
        updateDescription();
        invalidate();
    }

    private void updateDescription() {
        setContentDescription(T.f("赦免卡使用统计图表：周 %d 次，月 %d 次，年 %d 次，总计 %d 次",
                counts[0], counts[1], counts[2], counts[3]));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float panelPad = dp(1);
        rect.set(panelPad, panelPad, w - panelPad, h - panelPad);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(PANEL);
        canvas.drawRoundRect(rect, dp(16), dp(16), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(PANEL_LINE);
        canvas.drawRoundRect(rect, dp(16), dp(16), paint);

        float left = dp(16), right = w - dp(16);
        float plotTop = dp(32), plotBottom = h - dp(30);
        float plotH = Math.max(1, plotBottom - plotTop);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        for (int i = 0; i <= 2; i++) {
            float y = plotBottom - plotH * i / 2f;
            paint.setColor(i == 0 ? BASELINE : GRID);
            canvas.drawLine(left, y, right, y, paint);
        }

        int max = 1;
        for (int value : counts) max = Math.max(max, value);
        ensureShader(plotTop, plotBottom);

        String[] labels = {T.s("周"), T.s("月"), T.s("年"), T.s("总计")};
        float slot = (right - left) / 4f;
        float barW = Math.min(slot * 0.42f, dp(28));
        float radius = Math.min(barW / 2f, dp(8));
        paint.setTextAlign(Paint.Align.CENTER);

        for (int i = 0; i < 4; i++) {
            float cx = left + slot * i + slot / 2f;
            rect.set(cx - barW / 2f, plotTop, cx + barW / 2f, plotBottom);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(TRACK);
            canvas.drawRoundRect(rect, radius, radius, paint);

            int value = counts[i];
            if (value > 0) {
                float barH = Math.max(dp(4), plotH * Math.min(1f, value / (float) max));
                rect.set(cx - barW / 2f, plotBottom - barH, cx + barW / 2f, plotBottom);
                paint.setShader(barShader);
                canvas.drawRoundRect(rect, radius, radius, paint);
                paint.setShader(null);
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(dp(15));
            paint.setColor(INK);
            canvas.drawText(String.valueOf(value), cx, dp(21), paint);

            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(dp(11));
            paint.setColor(LABEL);
            canvas.drawText(labels[i], cx, h - dp(10), paint);
        }
        paint.setTypeface(Typeface.DEFAULT);
    }

    private void ensureShader(float top, float bottom) {
        if (barShader != null && shaderTop == top && shaderBottom == bottom) return;
        shaderTop = top;
        shaderBottom = bottom;
        barShader = new LinearGradient(0, top, 0, bottom,
                0xFF2C9A6A, 0xFF145C3E, Shader.TileMode.CLAMP);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
