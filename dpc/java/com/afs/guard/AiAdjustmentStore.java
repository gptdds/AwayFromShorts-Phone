package com.afs.guard;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Counts successful AI/ops/cloud/restore edits to the protected configuration.
 *
 * <p>A count is recorded only after the new configuration is actually different from the
 * previous one. Code upgrades, installs, previews and ordinary app-internal UI edits do not
 * come through this store.</p>
 */
final class AiAdjustmentStore {
    static final String SP = "afs_ai_adjustment";
    private static final String K_TOTAL = "total";
    private static final String K_TODAY = "today";
    private static final String K_DAY = "day";
    private static final String K_WEEK = "week";
    private static final String K_WEEK_COUNT = "week_count";
    private static final String K_LAST_AT = "last_at";
    private static final String K_LAST_SOURCE = "last_source";
    private static final String K_PENALTY_RUNS = "penalty_runs";
    private static final String K_PENALTY_AT = "penalty_at";
    private static final String K_PENALTY_UNTIL = "penalty_until";
    private static final String K_PENALTY_CELLS = "penalty_cells";

    private AiAdjustmentStore() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    static synchronized int record(Context c, String source) {
        if (c == null) return 0;
        SharedPreferences p = prefs(c);
        long now = GuardClock.now(c).getTimeInMillis();
        String today = dayOf(c, now);
        int total = p.getInt(K_TOTAL, 0) + 1;
        int daily = today.equals(p.getString(K_DAY, "")) ? p.getInt(K_TODAY, 0) + 1 : 1;
        String week = weekKey(c, now);
        int weekly = week(c, now) + 1;
        if (!p.edit().putInt(K_TOTAL, total).putInt(K_TODAY, daily)
                .putString(K_DAY, today).putString(K_WEEK, week).putInt(K_WEEK_COUNT, weekly)
                .putLong(K_LAST_AT, now)
                .putString(K_LAST_SOURCE, source == null ? "" : source).commit()) {
            throw new IllegalStateException(T.s("AI 调整次数未能保存"));
        }
        return weekly;
    }

    static int total(Context c) {
        return week(c);
    }

    static int today(Context c) {
        return today(c, GuardClock.now(c).getTimeInMillis());
    }

    static int today(Context c, long now) {
        if (c == null) return 0;
        SharedPreferences p = prefs(c);
        String day = dayOf(c, now);
        return day.equals(p.getString(K_DAY, "")) ? p.getInt(K_TODAY, 0) : 0;
    }

    static int week(Context c) {
        return c == null ? 0 : week(c, GuardClock.now(c).getTimeInMillis());
    }

    /**
     * 周日 00:00 起算一周。旧版没有周计数，升级时用「今天的次数」作为本周
     * 起点；更早的历史累计不追认，避免把上几周的次数算进本周。
     */
    static int week(Context c, long now) {
        if (c == null) return 0;
        SharedPreferences p = prefs(c);
        Calendar clock = GuardClock.now(c);
        clock.setTimeInMillis(now);
        String week = weekKey(clock);
        String saved = p.getString(K_WEEK, "");
        if (week.equals(saved)) return p.getInt(K_WEEK_COUNT, 0);
        if (saved.isEmpty()) {
            String today = dayOf(c, now);
            int seed = today.equals(p.getString(K_DAY, "")) ? p.getInt(K_TODAY, 0) : 0;
            p.edit().putString(K_WEEK, week).putInt(K_WEEK_COUNT, seed).apply();
            return seed;
        }
        // 升级迁移：旧版存的是本周周一，新口径存周日。周一和周日同属一周，
        // 保留当前计数，避免升级当天被误清零。
        if (saved.equals(legacyMondayKey(clock))) {
            int count = p.getInt(K_WEEK_COUNT, 0);
            p.edit().putString(K_WEEK, week).apply();
            return count;
        }
        return 0;
    }

    static String weekStart(Context c) {
        return c == null ? "" : weekKey(c, GuardClock.now(c).getTimeInMillis());
    }

    static long lastAt(Context c) {
        return c == null ? 0L : prefs(c).getLong(K_LAST_AT, 0L);
    }

    static String lastSource(Context c) {
        return c == null ? "" : prefs(c).getString(K_LAST_SOURCE, "");
    }

    /** 记下最近一次禁忌惩罚的实际结果，便于事后核对。 */
    static synchronized void recordPenalty(Context c, long at, long until, int cells) {
        if (c == null) return;
        SharedPreferences p = prefs(c);
        p.edit().putInt(K_PENALTY_RUNS, p.getInt(K_PENALTY_RUNS, 0) + 1)
                .putLong(K_PENALTY_AT, at)
                .putLong(K_PENALTY_UNTIL, until)
                .putInt(K_PENALTY_CELLS, cells)
                .apply();
    }

    static int penaltyRuns(Context c) {
        return c == null ? 0 : prefs(c).getInt(K_PENALTY_RUNS, 0);
    }

    static long penaltyAt(Context c) {
        return c == null ? 0L : prefs(c).getLong(K_PENALTY_AT, 0L);
    }

    static long penaltyUntil(Context c) {
        return c == null ? 0L : prefs(c).getLong(K_PENALTY_UNTIL, 0L);
    }

    static int penaltyCells(Context c) {
        return c == null ? 0 : prefs(c).getInt(K_PENALTY_CELLS, 0);
    }

    static String summary(Context c) {
        return T.f("本周 %d 次 · 今日 %d 次", week(c), today(c));
    }

    static String detail(Context c) {
        long at = lastAt(c);
        String source = prefs(c).getString(K_LAST_SOURCE, "");
        String last = at <= 0L ? T.s("还没有记录")
                : new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(at));
        return T.f("本周通过 AI/外部通道调整了 %d 次（今日 %d 次）；每周日 00:00 清零重新累计。\n统计范围：冻结规则、时间限额、调整时段、断网、临时赦免、禁忌卡、学习联动、锁机、关键词、页面规则、屏幕上限等所有受保护配置。\n只有配置实际发生变化才计数；升级、安装、预览和只读操作不计。每次变化都会按当前禁忌卡惩罚设置延长冻结并扣减时间限额。\n最近一次：%s%s",
                week(c), today(c), last,
                source == null || source.isEmpty() ? "" : T.f("（%s）", source));
    }

    static String weekKey(Context c, long now) {
        Calendar clock = GuardClock.now(c);
        clock.setTimeInMillis(now);
        return weekKey(clock);
    }

    /** 本周周日 00:00 的时间戳；罚时按这个周界清零。 */
    static long weekStartMs(Context c, long now) {
        Calendar clock = GuardClock.now(c);
        clock.setTimeInMillis(now);
        return weekStartMs(clock);
    }

    /** 纯换算（离线可测）：给定时钟上本周周日 00:00。 */
    static long weekStartMs(Calendar clock) {
        int offset = clock.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY;
        clock.add(Calendar.DAY_OF_MONTH, -offset);
        clock.set(Calendar.HOUR_OF_DAY, 0);
        clock.set(Calendar.MINUTE, 0);
        clock.set(Calendar.SECOND, 0);
        clock.set(Calendar.MILLISECOND, 0);
        return clock.getTimeInMillis();
    }

    /** 周日为一周起点；返回该周周日的 yyyy-MM-dd。 */
    static String weekKey(Calendar clock) {
        Calendar c = (Calendar) clock.clone();
        int offset = c.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY;
        c.add(Calendar.DAY_OF_MONTH, -offset);
        return dateKey(c);
    }

    /** 旧版周一键，仅用于把升级前的本周计数迁移到周日周。 */
    private static String legacyMondayKey(Calendar clock) {
        Calendar c = (Calendar) clock.clone();
        int offset = c.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY;
        c.add(Calendar.DAY_OF_MONTH, -offset + 1);
        return dateKey(c);
    }

    private static String dateKey(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.getTime());
    }

    private static String dayOf(Context c, long now) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                .format(new Date(now));
    }
}
