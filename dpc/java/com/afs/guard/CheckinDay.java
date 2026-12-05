package com.afs.guard;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 「打卡的一天」从几点开始。
 *
 * 默认 23:00（{@link #DEFAULT_HOUR}），可在自律设置里改小时和分钟。
 * 和每日限额的 {@link DayBoundary} 是两套独立配置：额度按额度日翻页，
 * 打卡记录按这里翻页。所有打卡日判断都必须走 {@link #today(Context)}，
 * 不要再直接用墙上时间的日期。
 */
public final class CheckinDay {

    static final String SP = "afs_checkin_day";
    static final String KEY_HOUR = "hour";
    static final String KEY_MINUTE = "minute";
    /** 用户是否在设置里主动改过；旧版本没有这个标记。 */
    private static final String KEY_USER_SET = "user_set";
    /** 一次性迁移标记：把旧的额度日界并进来，只执行一次。 */
    private static final String KEY_MERGED = "merged_day_boundary";
    /** 一次性纠正标记：修掉旧额度日界 00:00 覆盖默认 23:00 的问题。 */
    private static final String KEY_ZERO_FIX = "merged_zero_fix";

    public static final int DEFAULT_HOUR = 23;
    public static final int DEFAULT_MINUTE = 0;

    /** 进程内缓存：给不带 Context 的纯模型（记忆卡、题库）复用同一个日界。 */
    private static volatile int cachedHour = -1;
    private static volatile int cachedMinute = 0;

    private CheckinDay() {
    }

    public static int hour(Context c) {
        if (c == null) return DEFAULT_HOUR;
        return active(c)[0];
    }

    public static int minute(Context c) {
        if (c == null) return DEFAULT_MINUTE;
        return active(c)[1];
    }

    public static boolean saveTime(Context c, int hour, int minute) {
        if (c == null) return false;
        if (hour < 0 || hour > 23) throw new IllegalArgumentException(T.s("重置时刻只能是 0–23 时"));
        if (minute < 0 || minute > 59) throw new IllegalArgumentException(T.s("分钟只能是 0–59"));
        return prefs(c).edit()
                .putInt(KEY_HOUR, hour)
                .putInt(KEY_MINUTE, minute)
                .putBoolean(KEY_USER_SET, true)
                .commit();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /**
     * 合并后的唯一日界：打卡、统计和时间限额共用这一组值。
     *
     * <p>旧版的额度日界保存在 {@code afs_day_boundary}。这里只在打卡日界从未保存过
     * 时迁移一次：旧的额度日界如果被用户显式改过，就沿用它；否则保持默认 23:00。</p>
     */
    private static int[] active(Context c) {
        SharedPreferences p = prefs(c);
        migrateLegacy(c, p);
        fixMergedZero(c, p);
        int hour = saneHour(p.getInt(KEY_HOUR, DEFAULT_HOUR));
        int minute = saneMinute(p.getInt(KEY_MINUTE, DEFAULT_MINUTE));
        remember(hour, minute);
        return new int[]{hour, minute};
    }

    /** 内部缓存入口；离线测试也用它固定日界。 */
    static void remember(int hour, int minute) {
        cachedHour = saneHour(hour);
        cachedMinute = saneMinute(minute);
    }

    /** 清掉缓存、退回自然日（只给离线测试复位）。 */
    static void forget() {
        cachedHour = -1;
        cachedMinute = 0;
    }

    /** 让纯模型在第一次用到日界前先加载用户设置。 */
    static void prime(Context c) {
        if (c != null) hour(c);
    }

    private static void migrateLegacy(Context c, SharedPreferences p) {
        if (p.contains(KEY_HOUR) || p.contains(KEY_MINUTE) || p.getBoolean(KEY_MERGED, false)) {
            return;
        }
        SharedPreferences old = c.getSharedPreferences("afs_day_boundary", Context.MODE_PRIVATE);
        SharedPreferences.Editor edit = p.edit().putBoolean(KEY_MERGED, true);
        boolean hasPending = old.contains("pending_hour");
        if (old.contains("reset_hour") || old.contains("reset_minute") || hasPending) {
            int hour = hasPending
                    ? old.getInt("pending_hour", DEFAULT_HOUR)
                    : old.getInt("reset_hour", DEFAULT_HOUR);
            int minute = hasPending
                    ? old.getInt("pending_minute", DEFAULT_MINUTE)
                    : old.getInt("reset_minute", DEFAULT_MINUTE);
            // 旧额度日界的默认值是 00:00，那不是用户的选择，不能覆盖打卡/统计默认的 23:00。
            if (hasPending || hour != 0 || minute != 0) {
                edit.putInt(KEY_HOUR, saneHour(hour)).putInt(KEY_MINUTE, saneMinute(minute));
            }
        }
        edit.commit();
    }

    /** 已经迁移成 00:00 的设备纠正一次：只有用户没主动改过才回到默认 23:00。 */
    private static void fixMergedZero(Context c, SharedPreferences p) {
        if (p.getBoolean(KEY_ZERO_FIX, false)) {
            return;
        }
        SharedPreferences.Editor edit = p.edit().putBoolean(KEY_ZERO_FIX, true);
        if (!p.getBoolean(KEY_USER_SET, false)
                && p.getInt(KEY_HOUR, DEFAULT_HOUR) == 0
                && p.getInt(KEY_MINUTE, DEFAULT_MINUTE) == 0) {
            edit.putInt(KEY_HOUR, DEFAULT_HOUR).putInt(KEY_MINUTE, DEFAULT_MINUTE);
        }
        edit.commit();
    }

    private static int saneHour(int value) {
        return value < 0 || value > 23 ? DEFAULT_HOUR : value;
    }

    private static int saneMinute(int value) {
        return value < 0 || value > 59 ? DEFAULT_MINUTE : value;
    }

    /** 此刻所属「打卡日」的起点。 */
    public static long startMs(long now, int hour, int minute) {
        int h = hour < 0 || hour > 23 ? DEFAULT_HOUR : hour;
        int m = minute < 0 || minute > 59 ? DEFAULT_MINUTE : minute;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        int current = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        c.set(Calendar.HOUR_OF_DAY, h);
        c.set(Calendar.MINUTE, m);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (current < h * 60 + m) c.add(Calendar.DAY_OF_MONTH, -1);
        return c.getTimeInMillis();
    }

    public static long startMs(Context c, long now) {
        return startMs(now, hour(c), minute(c));
    }

    public static String key(long now, int hour, int minute) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new Date(startMs(now, hour, minute)));
    }

    public static String key(Context c, long now) {
        return key(now, hour(c), minute(c));
    }

    /** 带缓存日界的日期键；缓存尚未建立时退回自然日（离线测试、首次启动前）。 */
    static String appDayKey(long now) {
        int hour = cachedHour;
        if (hour < 0) {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(now));
        }
        return key(now, hour, cachedMinute);
    }

    /** 此刻所属打卡日的起点；缓存未建立时退回自然零点。 */
    static long appDayStart(long now) {
        int hour = cachedHour;
        if (hour < 0) return naturalStart(now);
        return startMs(now, hour, cachedMinute);
    }

    /** 此刻所属打卡日的下一翻页点（不含），缓存未建立时退回下一个自然零点。 */
    static long appDayEnd(long now) {
        int hour = cachedHour;
        if (hour < 0) {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(naturalStart(now));
            c.add(Calendar.DAY_OF_MONTH, 1);
            return c.getTimeInMillis();
        }
        return nextResetMs(now, hour, cachedMinute);
    }

    private static long naturalStart(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 现在的打卡日期（yyyy-MM-dd）。 */
    public static String today(Context c) {
        if (c == null) {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        }
        return key(c, GuardClock.now(c).getTimeInMillis());
    }

    /** 下一次翻页时刻，用来显示「几点重置」。 */
    public static long nextResetMs(long now, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(startMs(now, hour, minute));
        c.add(Calendar.DAY_OF_MONTH, 1);
        return c.getTimeInMillis();
    }

    public static long nextResetMs(Context c, long now) {
        return nextResetMs(now, hour(c), minute(c));
    }

    public static String label(Context c) {
        return label(hour(c), minute(c));
    }

    public static String label(int hour, int minute) {
        int h = hour < 0 || hour > 23 ? DEFAULT_HOUR : hour;
        int m = minute < 0 || minute > 59 ? DEFAULT_MINUTE : minute;
        if (m == 0) {
            return h == 0 ? T.s("每日零点") : String.format(Locale.CHINA, T.s("每日 %d:00"), h);
        }
        return String.format(Locale.CHINA, T.s("每日 %02d:%02d"), h, m);
    }
}
