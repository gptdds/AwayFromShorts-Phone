package com.afs.guard;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;

/**
 * An app-specific, one-off exemption from schedules and usage quotas.
 *
 * <p>The saved range is a concrete start/end timestamp, not a weekday or daily
 * repeat. It can only be created, extended or cleared from the adjustment
 * window. Study linkage, network blocking, punishments and key gates keep
 * working.</p>
 */
public final class TemporaryPardon {
    static final String SP = "afs_temporary_pardon";
    private static final String K_PACKAGE = "package";
    private static final String K_PACKAGES = "packages";
    private static final String K_START_AT = "start_at";
    private static final String K_END_AT = "end_at";

    // 1.92.9 stored one concrete start/end timestamp.
    private static final String LEGACY_START = "start";
    private static final String LEGACY_END = "end";

    // 1.92.10 briefly stored a daily clock range.
    private static final String DAILY_START = "start_minute";
    private static final String DAILY_END = "end_minute";
    private static final String DAILY_DAYS = "days";

    private static final long MINUTE = 60_000L;
    private static final long DAY = 24 * 60 * MINUTE;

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
            save(p, out);
            return out;
        }

        start = p.getLong(LEGACY_START, 0L);
        end = p.getLong(LEGACY_END, 0L);
        if (valid(pkg, start, end)) {
            Window out = new Window(pkg, start, end);
            save(p, out);
            return out;
        }
        return migrateDaily(p, pkg);
    }

    /**
     * Convert a daily clock range from 1.92.10 into the next concrete
     * occurrence, so it does not keep repeating after the upgrade.
     */
    private static Window migrateDaily(SharedPreferences p, String pkg) {
        int start = p.getInt(DAILY_START, -1);
        int end = p.getInt(DAILY_END, -1);
        if (pkg == null || pkg.isEmpty()
                || start < 0 || start >= 1440 || end < 0 || end >= 1440 || start == end) {
            return null;
        }
        Window out = fromDaily(pkg, start, end, System.currentTimeMillis());
        save(p, out);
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
            // The 00:00–end half of yesterday's cross-midnight range.
            long previousStart = start - DAY;
            long previousEnd = end - DAY;
            if (now >= previousStart && now < previousEnd) {
                start = previousStart;
                end = previousEnd;
            }
        }
        return new Window(pkg, start, end);
    }

    public static synchronized void set(Context c, String pkg, long startAt, long endAt) {
        set(c, pkg == null ? Collections.<String>emptySet() : Collections.singleton(pkg),
                startAt, endAt);
    }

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
        if (!save(prefs(c), new Window(clean, startAt, endAt))) {
            throw new IllegalStateException(T.s("临时赦免未能保存"));
        }
    }

    private static boolean valid(String pkg, long start, long end) {
        return valid(pkg == null || pkg.isEmpty()
                ? Collections.<String>emptySet() : Collections.singleton(pkg), start, end);
    }

    private static boolean valid(Set<String> pkgs, long start, long end) {
        return pkgs != null && !pkgs.isEmpty() && start > 0L && end > start;
    }

    private static boolean save(SharedPreferences p, Window w) {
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

    public static void clear(Context c) {
        if (c == null) return;
        if (!canEdit(c)) {
            throw new IllegalStateException(
                    T.f("临时赦免只能在调整时段 %s 内修改", TimeWindow.label(c)));
        }
        clearStored(prefs(c));
    }

    /**
     * 总开关关闭时仍允许预设，这样重新开启后不必再等调整时段；
     * 总开关开启时，创建、延长、清除仍只能在调整时段（或首次安装宽限）内进行。
     */
    static boolean canEdit(Context c) {
        if (c == null) return false;
        return editable(MasterSwitch.enabled(c), TimeWindow.on(c), Config.inGrace(c));
    }

    static boolean editable(boolean masterOn, boolean inWindow, boolean grace) {
        return !masterOn || inWindow || grace;
    }

    private static void clearStored(SharedPreferences p) {
        if (p.getAll().isEmpty()) return;
        p.edit().clear().apply();
    }

    /** True only for the selected package while the one-off range is active. */
    public static boolean active(Context c, String pkg, long now) {
        Window w = window(c);
        return covers(w, pkg) && active(w, now);
    }

    static boolean covers(Window w, String pkg) {
        return w != null && pkg != null && w.pkgs.contains(pkg);
    }

    static boolean active(Window w, long now) {
        return w != null && now >= w.start && now < w.end;
    }

    /** A one-off pardon is finished once its end passes. */
    static boolean expired(Window w, long now) {
        return w != null && now >= w.end;
    }

    /**
     * Resets an expired pardon so the overview row goes back to "未开启" and the
     * guard cannot keep serving a stale exemption. Runs from {@link Guard#apply}.
     */
    public static synchronized boolean expireIfDue(Context c, long now) {
        if (c == null) return false;
        Window w = window(c);
        if (!expired(w, now)) return false;
        clearStored(prefs(c));
        return true;
    }

    /** The next start/end boundary that needs a guard re-evaluation. */
    public static long nextBoundary(Context c, long now) {
        return nextBoundaryOf(window(c), now);
    }

    static long nextBoundaryOf(Window w, long now) {
        if (w == null) return Long.MAX_VALUE;
        if (now < w.start) return w.start;
        if (now < w.end) return w.end;
        return Long.MAX_VALUE;
    }

    public static String signature(Context c, long now) {
        Window w = window(c);
        if (w == null) return "0";
        return new TreeSet<>(w.pkgs) + "|" + w.start + "|" + w.end;
    }

    public static String summary(Context c) {
        Window w = window(c);
        boolean masterOn = MasterSwitch.enabled(c);
        if (w == null) return masterOn
                ? T.s("未开启 · 选择应用和时间段")
                : T.s("未开启 · 总开关关闭，可提前预设");
        long now = GuardClock.now(c).getTimeInMillis();
        String state = now < w.start ? T.s("等待生效")
                : now < w.end ? T.s("生效中") : T.s("已结束");
        String apps = appText(c, w.pkgs);
        if (!masterOn) {
            return T.f("总开关关闭 · 已预设 %s · %s",
                    apps, rangeText(w.start, w.end));
        }
        return T.f("%s · %s · %s", state,
                apps, rangeText(w.start, w.end));
    }

    static String editHint(Context c) {
        return MasterSwitch.enabled(c)
                ? T.s("指定一个或多个应用和一次性时间段；只能在调整时段内修改")
                : T.s("总开关关闭，可提前预设；开启总开关后生效");
    }

    private static String appText(Context c, Set<String> pkgs) {
        if (pkgs.size() == 1) {
            return Guard.labelOf(c.getPackageManager(), pkgs.iterator().next());
        }
        return T.f("%d 个应用", pkgs.size());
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
        return left + "–" + right;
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
