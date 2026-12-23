package com.afs.guard;

import android.content.Context;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 每日额度的「一天」从几点开始。
 *
 * 自 1.92.68 起与打卡、统计共用同一个重置时刻（「每日重置时间」），唯一的存储
 * 在 {@link CheckinDay}（默认 23:00）；这里保留额度侧的函数名做兼容代理。
 * 旧版的 {@code afs_day_boundary} 只在从未设置过打卡日界时迁移一次。
 * 它与「调整时段」({@link TimeWindow}) 是两套独立配置，互不联动。
 * 注意：跨设备共享要求两边同一天翻页，若要改重置时刻必须同步电脑端。
 *
 * 语义只有一个：{@link #startMs(long, int)} 返回「此刻所属额度日的起点」。
 * 所有日界判断（账本翻页、使用记录拉取起点）都必须走它，别各自 set(HOUR_OF_DAY,0)。
 */
public final class DayBoundary {

    static final String SP = "afs_day_boundary";
    static final String KEY_HOUR = "reset_hour";
    /** 一次性迁移标记：旧版的 8 点/11 点默认值统一迁到零点，只做一次。 */
    static final String KEY_UNIFIED_0 = "unified_0am";

    /**
     * 零点。旧版默认的 8 点/11 点会在升级后迁到这里；自定义时刻保留。
     *
     * 改这个值等于移动日界：在新日界之后改，今天的账本键不变、用量保留；
     * 在新日界之前改，会把刚过去的这几个小时划到「昨天」。
     */
    public static final int DEFAULT_HOUR = 0;

    private DayBoundary() {
    }

    public static int hour(Context c) {
        return CheckinDay.hour(c);
    }

    public static boolean saveHour(Context c, int hour) {
        return saveTime(c,hour,0);
    }

    public static int minute(Context c) {
        return CheckinDay.minute(c);
    }

    public static boolean saveTime(Context c, int hour, int minute) {
        return CheckinDay.saveTime(c,hour,minute);
    }

    static long changeAt(long now,int active,long existing){return existing>now?existing:nextResetMs(now,active);}

    public static int selectedHour(Context c){return hour(c);}

    public static int selectedMinute(Context c){return minute(c);}

    public static String summary(Context c){
        return label(c);
    }

    /** 此刻所属额度日的起点。hour=0 时与旧的「本地零点」逐毫秒一致。 */
    public static long startMs(long now, int hour) {
        return startMs(now,hour,0);
    }

    public static long startMs(long now, int hour, int minute) {
        int reset = hour < 0 || hour > 23 ? DEFAULT_HOUR : hour;
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        int current = c.get(Calendar.HOUR_OF_DAY)*60+c.get(Calendar.MINUTE);
        c.set(Calendar.HOUR_OF_DAY, reset);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (current < reset*60+minute) c.add(Calendar.DAY_OF_MONTH, -1);
        return c.getTimeInMillis();
    }

    public static long startMs(Context c, long now) {
        return startMs(now, hour(c), minute(c));
    }

    /** 账本翻页判据：用的是额度日起点的日期，不是墙上时间的日期。 */
    public static String key(long now, int hour) {
        return key(now,hour,0);
    }

    public static String key(long now, int hour, int minute) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(startMs(now, hour,minute)));
    }

    public static String key(Context c, long now) {
        return key(now, hour(c), minute(c));
    }

    /** 下一次翻页时刻，用来给页面写「x 小时后重置」。 */
    public static long nextResetMs(long now, int hour) {
        return nextResetMs(now,hour,0);
    }

    public static long nextResetMs(long now, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(startMs(now, hour,minute));
        c.add(Calendar.DAY_OF_MONTH, 1);
        return c.getTimeInMillis();
    }

    /** 给界面用的一句话：默认整点写「每天早上 N 点」，其它整点仍按「每日 4:00」。 */
    public static String label(int hour) {
        int reset = hour < 0 || hour > 23 ? DEFAULT_HOUR : hour;
        return reset == 0 ? T.s("每日零点") : String.format(Locale.CHINA, T.s("每日 %d:00"), reset);
    }

    public static String label(Context c) {
        return label(hour(c),minute(c));
    }

    public static String label(int hour,int minute) {
        return minute==0?label(hour):String.format(Locale.CHINA,T.s("每日 %02d:%02d"),hour,minute);
    }
}
