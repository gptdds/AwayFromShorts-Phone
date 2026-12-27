package com.afs.guard;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Weekly pardon cards managed from the passion-card page.
 *
 * <p>A day card pardons every managed app for a configurable duration
 * (4 hours by default); three day cards are restored every week. An hour card pardons
 * up to three selected apps for four hours. Both are replenished together with
 * taboo penalties every Sunday at 00:00.</p>
 */
public final class TemporaryPardon {
    static final String SP = "afs_temporary_pardon";
    public static final int MAX_HOUR_APPS = 3;
    public static final int MAX_DAY_CARDS = 3;
    public static final long HOUR_DURATION_MS = 4L * 60L * 60L * 1000L;
    public static final long DEFAULT_DAY_DURATION_MS = 4L * 60L * 60L * 1000L;
    public static final long MIN_DAY_DURATION_MS = 60_000L;
    public static final long MAX_DAY_DURATION_MS = 24L * 60L * 60L * 1000L;

    private static final String K_PACKAGE = "package";
    private static final String K_PACKAGES = "packages";
    private static final String K_START_AT = "start_at";
    private static final String K_END_AT = "end_at";

    private static final String K_DAY_START = "day_start_at";
    private static final String K_DAY_END = "day_end_at";
    private static final String K_DAY_DURATION = "day_duration_ms";
    private static final String K_WEEK = "pardon_week";
    private static final String K_DAY_USED_WEEK = "day_used_week";
    private static final String K_DAY_USED_COUNT = "day_used_count";
    private static final String K_DAY_USED_TOTAL = "day_used_total";
    private static final String K_DAY_USED_MONTH = "day_used_month";
    private static final String K_DAY_MONTH_KEY = "day_month_key";
    private static final String K_DAY_USED_YEAR = "day_used_year";
    private static final String K_DAY_YEAR_KEY = "day_year_key";
    private static final String K_DAY_4H = "day_4h_v1";
    private static final String K_HOUR_USED_WEEK = "hour_used_week";

    private static final String LEGACY_START = "start";
    private static final String LEGACY_END = "end";
    private static final String DAILY_START = "start_minute";
    private static final String DAILY_END = "end_minute";
    private static final String DAILY_DAYS = "days";

    private static final long MINUTE = 60_000L;
    private static final long DAY = 24L * 60L * 60L * 1000L;

    public static final class Window {
        public final Set<String> pkgs;
        public final long start;
        public final long end;

        Window(String pkg, long start, long end) {
            this(Collections.singleton(pkg), start, end);
        }

        Window(Collection<String> pkgs, long start, long end) {
            this.pkgs = Collections.unmodifiableSet(new LinkedHashSet<>(pkgs));
            this.start = start;
            this.end = end;
        }
    }

    private TemporaryPardon() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /**
     * The active/future hour-card window. The historical name is retained
     * because Guard already consumes this shape.
     */
    public static Window window(Context c) {
        if (c == null) return null;
        SharedPreferences p = prefs(c);
        Set<String> pkgs = clean(p.getStringSet(K_PACKAGES, null));
        long start = p.getLong(K_START_AT, 0L);
        long end = p.getLong(K_END_AT, 0L);
        if (valid(pkgs, start, end)) return new Window(pkgs, start, end);

        String pkg = p.getString(K_PACKAGE, "");
        if (valid(pkg, start, end)) {
            Window out = new Window(pkg, start, end);
            saveHour(p, out);
            return out;
        }

        start = p.getLong(LEGACY_START, 0L);
        end = p.getLong(LEGACY_END, 0L);
        if (valid(pkg, start, end)) {
            Window out = new Window(pkg, start, end);
            saveHour(p, out);
            return out;
        }
        return migrateDaily(p, pkg);
    }

    /** The active/future day-card window. */
    public static Window dayWindow(Context c) {
        if (c == null) return null;
        SharedPreferences p = prefs(c);
        long start = p.getLong(K_DAY_START, 0L);
        long end = p.getLong(K_DAY_END, 0L);
        return start > 0L && end > start
                ? new Window(Collections.singleton("*"), start, end) : null;
    }

    private static Window migrateDaily(SharedPreferences p, String pkg) {
        int start = p.getInt(DAILY_START, -1);
        int end = p.getInt(DAILY_END, -1);
        if (pkg == null || pkg.isEmpty()
                || start < 0 || start >= 1440 || end < 0 || end >= 1440 || start == end) {
            return null;
        }
        Window out = fromDaily(pkg, start, end, System.currentTimeMillis());
        saveHour(p, out);
        return out;
    }

    static Window fromDaily(String pkg, int startMinute, int endMinute, long now) {
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(now);
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        long base = day.getTimeInMillis();
        long start = base + startMinute * MINUTE;
        long end = base + endMinute * MINUTE;
        if (end <= start) end += DAY;
        if (now >= end) {
            start += DAY;
            end += DAY;
        } else if (now < start && end > DAY) {
            long previousStart = start - DAY;
            long previousEnd = end - DAY;
            if (now >= previousStart && now < previousEnd) {
                start = previousStart;
                end = previousEnd;
            }
        }
        return new Window(pkg, start, end);
    }

    /** Compatibility entry used by older callers/device tests. */
    public static synchronized void set(Context c, String pkg, long startAt, long endAt) {
        set(c, pkg == null ? Collections.<String>emptySet() : Collections.singleton(pkg),
                startAt, endAt);
    }

    /** Compatibility entry for an already-created hour-card window. */
    public static synchronized void set(Context c, Collection<String> pkgs,
                                        long startAt, long endAt) {
        if (c == null) throw new IllegalArgumentException(T.s("临时赦免不可用"));
        if (!canEdit(c)) {
            throw new IllegalStateException(
                    T.f("临时赦免只能在调整时段 %s 内修改", TimeWindow.label(c)));
        }
        Set<String> clean = clean(pkgs);
        if (clean.isEmpty()) {
            throw new IllegalArgumentException(T.s("先选择要赦免的应用"));
        }
        if (endAt <= startAt) {
            throw new IllegalArgumentException(T.s("结束时间必须晚于开始时间"));
        }
        if (endAt <= GuardClock.now(c).getTimeInMillis()) {
            throw new IllegalArgumentException(T.s("结束时间必须晚于现在"));
        }
        SharedPreferences p = prefs(c);
        normalizeWeek(c, GuardClock.now(c).getTimeInMillis());
        if (!saveHour(p, new Window(clean, startAt, endAt))) {
            throw new IllegalStateException(T.s("临时赦免未能保存"));
        }
        markUsed(p, K_HOUR_USED_WEEK);
    }

    /** Use the weekly day card now, covering every managed app for the configured duration. */
    public static synchronized void useDay(Context c) {
        if (c == null) throw new IllegalStateException(T.s("赦免卡不可用"));
        long now = GuardClock.now(c).getTimeInMillis();
        SharedPreferences p = prefs(c);
        normalizeWeek(c, now);
        int used = Math.min(MAX_DAY_CARDS, Math.max(0, usedDayCount(p)));
        int total = totalUsed(p);
        Calendar clock = GuardClock.now(c);
        clock.setTimeInMillis(now);
        String month = monthKey(clock);
        String year = yearKey(clock);
        int monthUsed = currentPeriodCount(p, K_DAY_MONTH_KEY, K_DAY_USED_MONTH, month, total);
        int yearUsed = currentPeriodCount(p, K_DAY_YEAR_KEY, K_DAY_USED_YEAR, year, total);
        if (used >= MAX_DAY_CARDS) {
            throw new IllegalStateException(T.s("本周的赦免卡已用完，周日 00:00 后恢复"));
        }
        Window active = dayWindow(c);
        long duration=dayDuration(c);
        long start = active != null && now < active.end ? active.start : now;
        long end = stackedEnd(active == null ? 0L : active.end, now, duration);
        if (!p.edit().putLong(K_DAY_START, start).putLong(K_DAY_END, end)
                .putInt(K_DAY_USED_COUNT, used + 1)
                .putInt(K_DAY_USED_TOTAL, incrementTotal(total))
                .putString(K_DAY_MONTH_KEY, month)
                .putInt(K_DAY_USED_MONTH, incrementTotal(monthUsed))
                .putString(K_DAY_YEAR_KEY, year)
                .putInt(K_DAY_USED_YEAR, incrementTotal(yearUsed))
                .putBoolean(K_DAY_USED_WEEK, true)
                .putString(K_WEEK, weekKey(c, now)).commit()) {
            throw new IllegalStateException(T.s("赦免卡未能保存"));
        }
    }

    /** 叠加后的结束时刻：生效中从原结束点续接，否则从现在起算。 */
    static long stackedEnd(long activeEnd, long now, long duration) {
        long base = activeEnd > now ? activeEnd : now;
        return base > Long.MAX_VALUE - duration ? Long.MAX_VALUE : base + duration;
    }

    /** 日赦免卡是否正在生效（全局豁免：恢复屏幕颜色等）。 */
    public static boolean dayPardonActive(Context c) {
        if (c == null) return false;
        long now = GuardClock.now(c).getTimeInMillis();
        return active(dayWindow(c), now);
    }

    /** 现在再使用一张日赦免卡后的结束时刻（不落盘，用于确认框）。 */
    public static long dayEndAfterUse(Context c) {
        if (c == null) return 0L;
        long now = GuardClock.now(c).getTimeInMillis();
        Window active = dayWindow(c);
        return stackedEnd(active == null ? 0L : active.end, now, dayDuration(c));
    }

    /** Current day-card duration; defaults to 4 hours. One-time upgrade forces 4h. */
    public static long dayDuration(Context c) {
        if (c == null) return DEFAULT_DAY_DURATION_MS;
        SharedPreferences p = prefs(c);
        if (!p.getBoolean(K_DAY_4H, false)) {
            p.edit().putLong(K_DAY_DURATION, DEFAULT_DAY_DURATION_MS)
                    .putBoolean(K_DAY_4H, true).commit();
        }
        return clampDayDuration(p.getLong(K_DAY_DURATION, DEFAULT_DAY_DURATION_MS));
    }

    static long clampDayDuration(long millis) {
        return Math.max(MIN_DAY_DURATION_MS, Math.min(MAX_DAY_DURATION_MS, millis));
    }

    /** Duration changes are deliberately stricter than other pardon edits: adjustment window only. */
    public static boolean dayDurationEditable(Context c) {
        return c != null && TimeWindow.on(c);
    }

    public static synchronized void setDayDuration(Context c, long millis) {
        if (c == null) throw new IllegalArgumentException(T.s("赦免卡不可用"));
        if (!dayDurationEditable(c)) {
            throw new IllegalStateException(T.f(
                    "赦免时长只能在调整时段 %s 内修改", TimeWindow.label(c)));
        }
        if (millis < MIN_DAY_DURATION_MS || millis > MAX_DAY_DURATION_MS) {
            throw new IllegalArgumentException(T.s("赦免时长只能是 1 分钟–24 小时"));
        }
        if (!prefs(c).edit().putLong(K_DAY_DURATION, millis).commit()) {
            throw new IllegalStateException(T.s("赦免时长未能保存"));
        }
    }

    static String dayDurationText(Context c) {
        return durationText(dayDuration(c));
    }

    static String durationText(long millis) {
        long minutes=Math.max(1L,Math.round(millis/(double)MINUTE));
        long hours=minutes/60L;
        long rest=minutes%60L;
        if (hours>0&&rest>0) return T.f("%d 小时 %d 分钟",hours,rest);
        if (hours>0) return T.f("%d 小时",hours);
        return T.f("%d 分钟",rest);
    }

    /** Use the weekly hour card now for one to three apps, for four hours. */
    public static synchronized void useHour(Context c, Collection<String> pkgs) {
        if (c == null) throw new IllegalStateException(T.s("时赦免卡不可用"));
        long now = GuardClock.now(c).getTimeInMillis();
        SharedPreferences p = prefs(c);
        normalizeWeek(c, now);
        if (p.getBoolean(K_HOUR_USED_WEEK, false)) {
            throw new IllegalStateException(T.s("本周的时赦免卡已经用过，周日 00:00 后恢复"));
        }
        Window active = window(c);
        if (active != null && now < active.end) {
            throw new IllegalStateException(T.s("上一张时赦免卡仍在生效，结束后才能使用新卡"));
        }
        Set<String> clean = clean(pkgs);
        if (clean.isEmpty()) throw new IllegalArgumentException(T.s("先选择要赦免的应用"));
        if (clean.size() > MAX_HOUR_APPS) {
            throw new IllegalArgumentException(T.s("一张时赦免卡最多只能选择 3 个应用"));
        }
        long end = now > Long.MAX_VALUE - HOUR_DURATION_MS
                ? Long.MAX_VALUE : now + HOUR_DURATION_MS;
        if (!saveHour(p, new Window(clean, now, end))) {
            throw new IllegalStateException(T.s("时赦免卡未能保存"));
        }
        markUsed(p, K_HOUR_USED_WEEK);
    }

    public static boolean dayAvailable(Context c) {
        if (c == null) return false;
        long now = GuardClock.now(c).getTimeInMillis();
        normalizeWeek(c, now);
        return dayRemaining(usedDayCount(prefs(c))) > 0;
    }

    /** Remaining day cards from a used count (0..MAX_DAY_CARDS). */
    static int dayRemaining(int used) {
        return Math.max(0, MAX_DAY_CARDS - Math.max(0, used));
    }

    private static int usedDayCount(SharedPreferences p) {
        if (p.contains(K_DAY_USED_COUNT)) return p.getInt(K_DAY_USED_COUNT, 0);
        return p.getBoolean(K_DAY_USED_WEEK, false) ? 1 : 0;
    }

    static int totalUsed(boolean hasStoredTotal, int storedTotal, int weeklyUsed) {
        if (hasStoredTotal) return Math.max(0, storedTotal);
        return Math.min(MAX_DAY_CARDS, Math.max(0, weeklyUsed));
    }

    static int incrementTotal(int total) {
        return total < Integer.MAX_VALUE ? Math.max(0, total) + 1 : Integer.MAX_VALUE;
    }

    private static int totalUsed(SharedPreferences p) {
        return totalUsed(p.contains(K_DAY_USED_TOTAL), p.getInt(K_DAY_USED_TOTAL, 0),
                usedDayCount(p));
    }

    /** 本周已使用次数（0..MAX_DAY_CARDS）。 */
    public static int dayUsedThisWeek(Context c) {
        if (c == null) return 0;
        long now = GuardClock.now(c).getTimeInMillis();
        normalizeWeek(c, now);
        return Math.min(MAX_DAY_CARDS, Math.max(0, usedDayCount(prefs(c))));
    }

    /** 累计使用赦免卡的次数，不随周/月/年重置而清零。 */
    public static int dayUsedTotal(Context c) {
        if (c == null) return 0;
        long now = GuardClock.now(c).getTimeInMillis();
        normalizeWeek(c, now);
        return totalUsed(prefs(c));
    }

    static int periodCount(boolean samePeriod, int stored) {
        return samePeriod ? Math.max(0, stored) : 0;
    }

    private static int currentPeriodCount(SharedPreferences p, String keyName,
                                          String countName, String currentKey, int legacyTotal) {
        String storedKey = p.getString(keyName, "");
        if (storedKey.isEmpty()) return Math.max(0, legacyTotal);
        return periodCount(currentKey.equals(storedKey), p.getInt(countName, 0));
    }

    static String monthKey(Calendar clock) {
        return String.format(Locale.US, "%04d-%02d",
                clock.get(Calendar.YEAR), clock.get(Calendar.MONTH) + 1);
    }

    static String yearKey(Calendar clock) {
        return String.format(Locale.US, "%04d", clock.get(Calendar.YEAR));
    }

    /** 本月使用赦免卡的次数；跨月后自动从 0 重新统计，总计保留。 */
    public static int dayUsedMonth(Context c) {
        if (c == null) return 0;
        long now = GuardClock.now(c).getTimeInMillis();
        normalizeWeek(c, now);
        SharedPreferences p = prefs(c);
        Calendar clock = GuardClock.now(c);
        clock.setTimeInMillis(now);
        String current = monthKey(clock);
        if (!p.contains(K_DAY_MONTH_KEY)) {
            int legacy = totalUsed(p);
            p.edit().putString(K_DAY_MONTH_KEY, current)
                    .putInt(K_DAY_USED_MONTH, legacy).commit();
            return legacy;
        }
        return periodCount(current.equals(p.getString(K_DAY_MONTH_KEY, "")),
                p.getInt(K_DAY_USED_MONTH, 0));
    }

    /** 本年使用赦免卡的次数；跨年后自动从 0 重新统计，总计保留。 */
    public static int dayUsedYear(Context c) {
        if (c == null) return 0;
        long now = GuardClock.now(c).getTimeInMillis();
        normalizeWeek(c, now);
        SharedPreferences p = prefs(c);
        Calendar clock = GuardClock.now(c);
        clock.setTimeInMillis(now);
        String current = yearKey(clock);
        if (!p.contains(K_DAY_YEAR_KEY)) {
            int legacy = totalUsed(p);
            p.edit().putString(K_DAY_YEAR_KEY, current)
                    .putInt(K_DAY_USED_YEAR, legacy).commit();
            return legacy;
        }
        return periodCount(current.equals(p.getString(K_DAY_YEAR_KEY, "")),
                p.getInt(K_DAY_USED_YEAR, 0));
    }

    public static boolean hourAvailable(Context c) {
        if (c == null) return false;
        long now = GuardClock.now(c).getTimeInMillis();
        normalizeWeek(c, now);
        return !prefs(c).getBoolean(K_HOUR_USED_WEEK, false);
    }

    /** 每周各恢复一张，因此本周剩余数量只可能是 0 或 1。 */
    static int count(boolean available) {
        return available ? 1 : 0;
    }

    public static int dayCount(Context c) {
        if (c == null) return 0;
        long now = GuardClock.now(c).getTimeInMillis();
        normalizeWeek(c, now);
        return dayRemaining(usedDayCount(prefs(c)));
    }

    public static int hourCount(Context c) {
        return count(hourAvailable(c));
    }

    public static long weekStartMs(Context c) {
        return PenaltyStore.weekStartMs(c, GuardClock.now(c).getTimeInMillis());
    }

    static String weekKey(Context c, long now) {
        return PenaltyStore.weekKey(c, now);
    }

    static String weekKey(Calendar clock) {
        return PenaltyStore.weekKey(clock);
    }

    private static void normalizeWeek(Context c, long now) {
        SharedPreferences p = prefs(c);
        String week = weekKey(c, now);
        if (week.equals(p.getString(K_WEEK, ""))) return;
        p.edit().putString(K_WEEK, week)
                .putInt(K_DAY_USED_COUNT, 0)
                .putBoolean(K_DAY_USED_WEEK, false)
                .putBoolean(K_HOUR_USED_WEEK, false).commit();
    }

    private static void markUsed(SharedPreferences p, String key) {
        p.edit().putBoolean(key, true).commit();
    }

    private static boolean valid(String pkg, long start, long end) {
        return valid(pkg == null || pkg.isEmpty()
                ? Collections.<String>emptySet() : Collections.singleton(pkg), start, end);
    }

    private static boolean valid(Set<String> pkgs, long start, long end) {
        return pkgs != null && !pkgs.isEmpty() && start > 0L && end > start;
    }

    private static boolean saveHour(SharedPreferences p, Window w) {
        return p.edit().putStringSet(K_PACKAGES, new LinkedHashSet<>(w.pkgs))
                .remove(K_PACKAGE)
                .putLong(K_START_AT, w.start).putLong(K_END_AT, w.end)
                .remove(LEGACY_START).remove(LEGACY_END)
                .remove(DAILY_START).remove(DAILY_END).remove(DAILY_DAYS).commit();
    }

    private static Set<String> clean(Collection<String> values) {
        Set<String> out = new LinkedHashSet<>();
        if (values == null) return out;
        for (String value : values) {
            if (value == null) continue;
            String pkg = value.trim();
            if (!pkg.isEmpty()) out.add(pkg);
        }
        return out;
    }

    public static synchronized void clear(Context c) {
        if (c == null) return;
        if (!canEdit(c)) {
            throw new IllegalStateException(
                    T.f("临时赦免只能在调整时段 %s 内修改", TimeWindow.label(c)));
        }
        clearActive(prefs(c));
    }

    static boolean canEdit(Context c) {
        if (c == null) return false;
        return editable(MasterSwitch.enabled(c), TimeWindow.on(c), Config.inGrace(c));
    }

    static boolean editable(boolean masterOn, boolean inWindow, boolean grace) {
        return !masterOn || inWindow || grace;
    }

    private static void clearActive(SharedPreferences p) {
        p.edit().remove(K_PACKAGES).remove(K_PACKAGE).remove(K_START_AT).remove(K_END_AT)
                .remove(K_DAY_START).remove(K_DAY_END)
                .remove(LEGACY_START).remove(LEGACY_END)
                .remove(DAILY_START).remove(DAILY_END).remove(DAILY_DAYS).apply();
    }

    /** True for all managed apps while a day card is active, or selected apps on an hour card. */
    public static boolean active(Context c, String pkg, long now) {
        Window hour = window(c);
        return active(dayWindow(c), now) || covers(hour, pkg) && active(hour, now);
    }

    static boolean covers(Window w, String pkg) {
        return w != null && pkg != null && (w.pkgs.contains("*") || w.pkgs.contains(pkg));
    }

    static boolean active(Window w, long now) {
        return w != null && now >= w.start && now < w.end;
    }

    static boolean expired(Window w, long now) {
        return w != null && now >= w.end;
    }

    public static synchronized boolean expireIfDue(Context c, long now) {
        if (c == null) return false;
        SharedPreferences p = prefs(c);
        boolean changed = false;
        Window hour = window(c);
        if (expired(hour, now)) {
            p.edit().remove(K_PACKAGES).remove(K_PACKAGE)
                    .remove(K_START_AT).remove(K_END_AT).apply();
            changed = true;
        }
        Window day = dayWindow(c);
        if (expired(day, now)) {
            p.edit().remove(K_DAY_START).remove(K_DAY_END).apply();
            changed = true;
        }
        return changed;
    }

    public static long nextBoundary(Context c, long now) {
        return Math.min(nextBoundaryOf(window(c), now), nextBoundaryOf(dayWindow(c), now));
    }

    static long nextBoundaryOf(Window w, long now) {
        if (w == null) return Long.MAX_VALUE;
        if (now < w.start) return w.start;
        if (now < w.end) return w.end;
        return Long.MAX_VALUE;
    }

    public static String signature(Context c, long now) {
        return signatureOf(window(c)) + "|" + signatureOf(dayWindow(c));
    }

    private static String signatureOf(Window w) {
        return w == null ? "0" : new TreeSet<>(w.pkgs) + "|" + w.start + "|" + w.end;
    }

    public static String summary(Context c) {
        long now = GuardClock.now(c).getTimeInMillis();
        Window day = dayWindow(c);
        StringBuilder out = new StringBuilder();
        out.append(dayAvailable(c) ? T.s("赦免卡可用") : T.s("赦免卡本周已用"));
        if (day != null && now < day.end) {
            out.append(T.s(" · 全部应用至 ")).append(clock(day.end));
        }
        return out.toString();
    }

    static String editHint(Context c) {
        return T.f("每周日 00:00 恢复 3 张赦免卡；每张覆盖全部应用 %s。可在调整时段自定义时长。",
                dayDurationText(c));
    }

    static String rangeText(long startAt, long endAt) {
        Calendar start = Calendar.getInstance();
        start.setTimeInMillis(startAt);
        Calendar end = Calendar.getInstance();
        end.setTimeInMillis(endAt);
        String left = dateTime(start);
        int days = dayDiff(start, end);
        String right;
        if (days == 0) {
            right = clock(end);
        } else if (days == 1) {
            right = T.s("次日 ") + clock(end);
        } else {
            right = dateTime(end);
        }
        return left + "—" + right;
    }

    private static String dateTime(Calendar c) {
        return T.f("%d月%d日 %s", c.get(Calendar.MONTH) + 1,
                c.get(Calendar.DAY_OF_MONTH), clock(c));
    }

    static String dateTimeText(long at) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        return dateTime(c);
    }

    private static String clock(long at) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        return clock(c);
    }

    private static String clock(Calendar c) {
        return Rule.hm(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    private static int dayDiff(Calendar from, Calendar to) {
        Calendar a = (Calendar) from.clone();
        Calendar b = (Calendar) to.clone();
        a.set(Calendar.HOUR_OF_DAY, 0);
        a.set(Calendar.MINUTE, 0);
        a.set(Calendar.SECOND, 0);
        a.set(Calendar.MILLISECOND, 0);
        b.set(Calendar.HOUR_OF_DAY, 0);
        b.set(Calendar.MINUTE, 0);
        b.set(Calendar.SECOND, 0);
        b.set(Calendar.MILLISECOND, 0);
        return (int) Math.round((b.getTimeInMillis() - a.getTimeInMillis()) / (double) DAY);
    }
}
