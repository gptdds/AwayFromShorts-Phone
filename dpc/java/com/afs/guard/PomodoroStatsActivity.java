package com.afs.guard;

import android.os.Bundle;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.afs.guard.data.AfsRepositories;
import com.afs.guard.data.DataRecords;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 番茄钟使用时间：日、月、年、累计。只统计专注阶段，不含休息。 */
public final class PomodoroStatsActivity extends ThemedActivity {
    private Ui ui;
    private LinearLayout body;
    private ScrollView scroll;
    private boolean destroyed;
    private boolean loading = true;
    private String error = "";
    private Map<String, Long> days = new LinkedHashMap<>();
    private String today = "";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        render();
        load();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        worker.shutdownNow();
        super.onDestroy();
    }

    private void load() {
        loading = true;
        error = "";
        render();
        worker.execute(() -> {
            try {
                TimeZone zone = GuardClock.pin(this);
                String day = CheckinDay.today(this);
                AfsRepositories repositories = AfsRepositories.get(this);
                List<DataRecords.DailyStatRecord> rows =
                        repositories.statistics().range("2000-01-01", day, zone.getID());
                Map<String, Long> values = new LinkedHashMap<>();
                for (DataRecords.DailyStatRecord row : rows) {
                    values.put(row.localDate, row.focusDuration);
                }
                final String loadedDay = day;
                runOnUiThread(() -> {
                    if (destroyed) return;
                    days = values;
                    today = loadedDay;
                    loading = false;
                    render();
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (destroyed) return;
                    loading = false;
                    error = failure.getClass().getSimpleName();
                    render();
                });
            }
        });
    }

    private void render() {
        int y = scroll == null ? 0 : scroll.getScrollY();
        scroll = new ScrollView(this);
        ui.page(scroll);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(ui.dp(20), ui.dp(24), ui.dp(20), ui.dp(32));
        scroll.addView(body);
        setContentView(scroll);

        body.addView(action(T.s("返回"), this::finish));
        body.addView(ui.title(T.s("番茄钟使用统计")));
        body.addView(note(T.s("只统计专注阶段，不含休息时间；数据来自本机每日统计")));
        body.addView(note(T.f("统计周期：%s 起（24 小时）", CheckinDay.label(this))));

        if (loading) {
            body.addView(note(T.s("正在读取统计…")));
            return;
        }
        if (!error.isEmpty()) {
            body.addView(note(T.f("统计读取失败：%s", error)));
            body.addView(action(T.s("刷新"), this::load), ui.gap(12));
            return;
        }

        String month = today.length() >= 7 ? today.substring(0, 7) : today;
        String year = today.length() >= 4 ? today.substring(0, 4) : today;
        LinearLayout summary = ui.card();
        body.addView(summary, ui.gap(14));
        summary.addView(text(T.s("今日专注"), 13, ui.text2()));
        long todayMillis = PomodoroUsage.onDay(days, today);
        TextView figure = text(duration(todayMillis), 32, ui.text());
        SwissTypography.role(figure, SwissTypography.Role.NUMBER);
        summary.addView(figure);
        LinearLayout dialWrap = new LinearLayout(this);
        dialWrap.setGravity(Gravity.CENTER);
        dialWrap.setPadding(0, ui.dp(12), 0, ui.dp(2));
        dialWrap.addView(new ClockDial(true, todayMillis / 43_200_000f));
        summary.addView(dialWrap);
        TextView dialNote = text(T.s("表盘一圈 = 12 小时专注"), 11, ui.text3());
        dialNote.setGravity(Gravity.CENTER);
        summary.addView(dialNote);
        statRow(summary, T.s("本月"), PomodoroUsage.inMonth(days, month));
        statRow(summary, T.s("本年"), PomodoroUsage.inYear(days, year));
        statRow(summary, T.s("累计"), PomodoroUsage.total(days));

        LinearLayout recent = ui.card();
        body.addView(recent, ui.gap(14));
        recent.addView(text(T.s("最近 7 天"), 15, ui.text()));
        boolean any = false;
        long peak = 0L;
        int peakIndex = 0;
        java.util.List<String> dayLabels = new java.util.ArrayList<>();
        java.util.List<Long> dayValues = new java.util.ArrayList<>();
        Calendar cursor = Calendar.getInstance(GuardClock.pin(this));
        cursor.setTimeInMillis(CheckinDay.startMs(this, cursor.getTimeInMillis()));
        cursor.add(Calendar.DAY_OF_YEAR, -6);
        SimpleDateFormat key = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        key.setTimeZone(GuardClock.pin(this));
        SimpleDateFormat label = new SimpleDateFormat("M/d", Locale.CHINA);
        label.setTimeZone(GuardClock.pin(this));
        for (int i = 0; i < 7; i++) {
            String date = key.format(cursor.getTime());
            long value = PomodoroUsage.onDay(days, date);
            if (value > 0L) any = true;
            dayLabels.add(label.format(cursor.getTime()));
            dayValues.add(value);
            if (value > peak) {
                peak = value;
                peakIndex = dayValues.size() - 1;
            }
            cursor.add(Calendar.DAY_OF_YEAR, 1);
        }
        if (any) {
            LineChart chart = new LineChart(dayValues, peak);
            LinearLayout.LayoutParams chartParams =
                    new LinearLayout.LayoutParams(-1, ui.dp(176));
            chartParams.topMargin = ui.dp(12);
            recent.addView(chart, chartParams);

            LinearLayout axis = new LinearLayout(this);
            axis.setOrientation(LinearLayout.HORIZONTAL);
            axis.setPadding(ui.dp(8), 0, ui.dp(8), 0);
            for (int i = 0; i < dayLabels.size(); i++) {
                TextView labelView = text(dayLabels.get(i), 10,
                        i == dayLabels.size() - 1 ? ui.accent() : ui.text3());
                labelView.setGravity(Gravity.CENTER);
                axis.addView(labelView, new LinearLayout.LayoutParams(0, -2, 1f));
            }
            recent.addView(axis, ui.gap(6));
            recent.addView(text(T.f("峰值 %s · %s",
                    dayLabels.get(peakIndex), duration(peak)),
                    12, ui.text3()), ui.gap(10));
        } else {
            recent.addView(note(T.s("还没有专注记录，完成一轮番茄钟后再来看")));
        }

        body.addView(action(T.s("刷新"), this::load), ui.gap(12));
        scroll.post(() -> {
            if (!destroyed) scroll.scrollTo(0, y);
        });
    }

    private void statRow(LinearLayout parent, String label, long millis) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(0, ui.dp(10), 0, 0);
        TextView left = text(label, 14, ui.text2());
        left.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
        line.addView(left);
        line.addView(text(duration(millis), 17, ui.text()));
        parent.addView(line);
    }

    /**
     * 表盘。大表盘画 12 格刻度和一根指针，一圈代表 12 小时专注；
     * 最近 7 天使用下方折线图展示。
     */
    private final class ClockDial extends View {
        private final boolean big;
        private final float fraction;

        ClockDial(boolean big, float fraction) {
            super(PomodoroStatsActivity.this);
            this.big = big;
            this.fraction = Math.max(0f, Math.min(1f, fraction));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int size = big ? ui.dp(188) : ui.dp(20);
            setMeasuredDimension(size, size);
        }

        @Override protected void onDraw(Canvas canvas) {
            float inset = big ? ui.dp(7) : ui.dp(1.5f);
            float radius = Math.min(getWidth(), getHeight()) / 2f - inset;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;

            Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(big ? ui.dp(2f) : ui.dp(1.4f));
            rim.setColor(ui.line());
            canvas.drawCircle(cx, cy, radius, rim);

            if (big) {
                Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
                tick.setStrokeCap(Paint.Cap.ROUND);
                for (int i = 0; i < 12; i++) {
                    double angle = Math.toRadians(i * 30 - 90);
                    boolean quarter = i % 3 == 0;
                    float inner = radius - (quarter ? ui.dp(11) : ui.dp(6));
                    tick.setStrokeWidth(quarter ? ui.dp(2f) : ui.dp(1.1f));
                    tick.setColor(quarter ? ui.text3() : ui.line());
                    canvas.drawLine(
                            cx + (float) Math.cos(angle) * inner,
                            cy + (float) Math.sin(angle) * inner,
                            cx + (float) Math.cos(angle) * (radius - ui.dp(2)),
                            cy + (float) Math.sin(angle) * (radius - ui.dp(2)), tick);
                }
            }

            if (fraction > 0f) {
                Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
                arc.setStyle(Paint.Style.STROKE);
                arc.setStrokeCap(Paint.Cap.ROUND);
                arc.setStrokeWidth(big ? ui.dp(3f) : ui.dp(2f));
                arc.setColor(ui.accent());
                canvas.drawArc(cx - radius, cy - radius, cx + radius, cy + radius,
                        -90f, 360f * fraction, false, arc);
            }

            if (big) {
                Paint hand = new Paint(Paint.ANTI_ALIAS_FLAG);
                hand.setStrokeCap(Paint.Cap.ROUND);
                hand.setStrokeWidth(ui.dp(3f));
                hand.setColor(ui.accent());
                double angle = Math.toRadians(fraction * 360f - 90);
                float length = radius * 0.62f;
                canvas.drawLine(cx, cy,
                        cx + (float) Math.cos(angle) * length,
                        cy + (float) Math.sin(angle) * length, hand);
                Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                dot.setColor(ui.accent());
                canvas.drawCircle(cx, cy, ui.dp(3.5f), dot);
            } else {
                Paint core = new Paint(Paint.ANTI_ALIAS_FLAG);
                core.setColor(fraction > 0f ? ui.accent() : ui.line());
                canvas.drawCircle(cx, cy, ui.dp(1.8f), core);
            }
        }
    }

    /** 最近 7 天专注走势。按峰值归一化，折线下方填充主题色。 */
    private final class LineChart extends View {
        private final java.util.List<Long> values;
        private final long peak;

        LineChart(java.util.List<Long> values, long peak) {
            super(PomodoroStatsActivity.this);
            this.values = values;
            this.peak = Math.max(1L, peak);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            setMeasuredDimension(width, ui.dp(176));
        }

        @Override protected void onDraw(Canvas canvas) {
            if (values == null || values.isEmpty()) return;
            float left = ui.dp(8);
            float right = getWidth() - ui.dp(8);
            float top = ui.dp(14);
            float bottom = getHeight() - ui.dp(12);
            float plotWidth = Math.max(1f, right - left);
            float plotHeight = Math.max(1f, bottom - top);

            Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
            grid.setStyle(Paint.Style.STROKE);
            grid.setStrokeWidth(ui.dp(1));
            for (int i = 0; i <= 3; i++) {
                float y = top + plotHeight * i / 3f;
                grid.setColor(ui.soft(ui.line(), i == 3 ? 0.28f : 0.52f));
                canvas.drawLine(left, y, right, y, grid);
            }

            int count = values.size();
            float step = count <= 1 ? 0f : plotWidth / (count - 1);
            float[] xs = new float[count];
            float[] ys = new float[count];
            for (int i = 0; i < count; i++) {
                xs[i] = left + step * i;
                ys[i] = bottom - plotHeight * values.get(i) / (float) peak;
            }

            Path area = new Path();
            area.moveTo(xs[0], bottom);
            for (int i = 0; i < count; i++) area.lineTo(xs[i], ys[i]);
            area.lineTo(xs[count - 1], bottom);
            area.close();
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(ui.soft(ui.accent(), 0.82f));
            canvas.drawPath(area, fill);

            Path line = new Path();
            line.moveTo(xs[0], ys[0]);
            for (int i = 1; i < count; i++) line.lineTo(xs[i], ys[i]);
            Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(ui.dp(2.6f));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setColor(ui.accent());
            canvas.drawPath(line, stroke);

            Paint point = new Paint(Paint.ANTI_ALIAS_FLAG);
            point.setStyle(Paint.Style.FILL);
            for (int i = 0; i < count; i++) {
                boolean highlighted = values.get(i) == peak && peak > 1L;
                point.setColor(highlighted ? ui.accent() : ui.surface());
                canvas.drawCircle(xs[i], ys[i], ui.dp(highlighted ? 5.2f : 3.8f), point);
                if (!highlighted) {
                    point.setStyle(Paint.Style.STROKE);
                    point.setStrokeWidth(ui.dp(1.8f));
                    point.setColor(ui.accent());
                    canvas.drawCircle(xs[i], ys[i], ui.dp(3.8f), point);
                    point.setStyle(Paint.Style.FILL);
                }
            }
        }
    }

    private String duration(long millis) {
        long minutes = Math.max(0L, millis) / 60_000L;
        long hours = minutes / 60L;
        long rest = minutes % 60L;
        if (hours <= 0L) return T.f("%d 分钟", rest);
        if (rest == 0L) return T.f("%d 小时", hours);
        return T.f("%d 小时 %d 分", hours, rest);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private TextView note(String value) {
        TextView view = ui.sub(value);
        view.setPadding(0, ui.dp(8), 0, ui.dp(8));
        return view;
    }

    private TextView action(String title, Runnable run) {
        TextView view = text(title, 14, ui.accent());
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(ui.dp(44));
        view.setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8));
        view.setBackground(ui.round(ui.surface2(), 8));
        view.setOnClickListener(v -> run.run());
        return view;
    }
}
