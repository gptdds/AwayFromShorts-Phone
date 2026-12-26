package com.afs.guard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * 赦免卡使用统计图：周 / 月 / 年 / 总计四块独立面板，2×2 排列。
 *
 * <p>每块面板分别显示周期名、次数和一条迷你进度条，互不挤在同一坐标系里；
 * 进度条长度以四项中的最大值为参照，便于一眼看出各周期在全部使用中的相对占比。
 * 配色固定适配赦免卡的绿色卡面，深浅主题下都保持深绿高对比。</p>
 */
final class PardonChartView extends View {
    private static final int INK = 0xFF123F2D;
    private static final int LABEL = 0xFF24583F;
    private static final int PANEL = 0x33FFFFFF;
    private static final int PANEL_LINE = 0x33123F2D;
    private static final int TRACK = 0x24123F2D;
    private static final int BAR = 0xFF1E7A55;

    private final int[] counts = new int[4];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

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

        float pad = dp(1), gap = dp(8);
        float tileW = (w - pad * 2 - gap) / 2f;
        float tileH = (h - pad * 2 - gap) / 2f;
        if (tileW <= 0 || tileH <= 0) return;

        int max = 1;
        for (int value : counts) max = Math.max(max, value);
        String[] labels = {T.s("周"), T.s("月"), T.s("年"), T.s("总计")};
        float barH = 6 * getResources().getDisplayMetrics().density;

        for (int i = 0; i < 4; i++) {
            int row = i / 2, col = i % 2;
            float left = pad + col * (tileW + gap);
            float top = pad + row * (tileH + gap);
            float right = left + tileW, bottom = top + tileH;

            rect.set(left, top, right, bottom);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(PANEL);
            canvas.drawRoundRect(rect, dp(14), dp(14), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(PANEL_LINE);
            canvas.drawRoundRect(rect, dp(14), dp(14), paint);

            float inLeft = left + dp(12), inRight = right - dp(12);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.LEFT);

            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(dp(12));
            paint.setColor(LABEL);
            canvas.drawText(labels[i], inLeft, top + dp(22), paint);

            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setTextSize(dp(22));
            paint.setColor(INK);
            canvas.drawText(T.f("%d 次", counts[i]), inLeft, top + dp(52), paint);

            float trackTop = bottom - dp(18) - barH / 2f;
            float trackBottom = trackTop + barH;
            float radius = barH / 2f;
            rect.set(inLeft, trackTop, inRight, trackBottom);
            paint.setColor(TRACK);
            canvas.drawRoundRect(rect, radius, radius, paint);
            if (counts[i] > 0) {
                float usable = Math.max(1f, inRight - inLeft);
                float fill = Math.max(dp(8), usable * Math.min(1f, counts[i] / (float) max));
                rect.set(inLeft, trackTop, Math.min(inRight, inLeft + fill), trackBottom);
                paint.setColor(BAR);
                canvas.drawRoundRect(rect, radius, radius, paint);
            }
        }
        paint.setTypeface(Typeface.DEFAULT);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
