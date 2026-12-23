package com.afs.guard;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import java.util.Calendar;
import java.util.Locale;

/**
 * 定时专注：到了设定时刻自动打开番茄钟并开始一轮专注。
 *
 * <p>它只是番茄钟的一条排期，不参与冻结、限额、学习联动或总开关判定 ——
 * 到点要做的事和用户手点「开始专注」完全一致。闹钟只负责把番茄钟页叫起来，
 * 真正锁机仍由 {@link ToolboxActivity} 的 LockTask 路径完成。</p>
 *
 * <p>与「每日重置时间」「调整时段」都无关：专注日不翻账本，也不改额度。
 * 可以只在选定的星期触发；默认每天。</p>
 */
public final class FocusSchedule {

    static final String SP = "afs_focus_schedule";
    static final String ACTION = "com.afs.guard.FOCUS_SCHEDULE";

    /** 闹钟带到番茄钟页的两条信息：这一轮多少分钟、它是几点排的。 */
    static final String EXTRA_MINUTES = "focus_schedule_minutes";
    static final String EXTRA_AT = "focus_schedule_at";

    static final int REQUEST = 1301;
    private static final int REQUEST_OPEN = 1302;
    static final int NOTIFICATION_ID = 53;
    private static final String CHANNEL = "focus_schedule";

    private static final String K_ENABLED = "enabled";
    private static final String K_HOUR = "hour";
    private static final String K_MINUTE = "minute";
    private static final String K_MINUTES = "minutes";
    private static final String K_DAYS = "days";
    private static final String K_LAST_FIRED = "last_fired";

    static final int ALL_DAYS = Rule.ALL_DAYS;
    static final int DEFAULT_HOUR = 21;
    static final int DEFAULT_MINUTE = 0;
    static final int DEFAULT_MINUTES = FocusPlan.DEFAULT_FOCUS;
    static final int MIN_MINUTES = 1;
    static final int MAX_MINUTES = 180;

    /**
     * 闹钟晚到多久还算数。
     *
     * 超过这个窗口（关机、深度休眠、系统把闹钟拖了几个小时）就不补启动了 ——
     * 早上开机突然被锁 25 分钟只会让人莫名其妙；下一次照常排。
     */
    static final long GRACE_MS = 5L * 60L * 1000L;

    private FocusSchedule() {
    }

    /* ==================== 纯计算（离线测试直接覆盖） ==================== */

    static int saneHour(int hour) {
        return hour < 0 || hour > 23 ? DEFAULT_HOUR : hour;
    }

    static int saneMinute(int minute) {
        return minute < 0 || minute > 59 ? DEFAULT_MINUTE : minute;
    }

    static int saneMinutes(int minutes) {
        return minutes < MIN_MINUTES || minutes > MAX_MINUTES ? DEFAULT_MINUTES : minutes;
    }

    /** 一位都没选等于每天都触发，不把「全不选」当成永不触发。 */
    static int saneDays(int days) {
        int mask = days & ALL_DAYS;
        return mask == 0 ? ALL_DAYS : mask;
    }

    /** Calendar 的周日=1，这里换算成 Rule.DAY_NAMES 的周一=0。 */
    static boolean daySelected(Calendar c, int daysMask) {
        return (daysMask & (1 << ((c.get(Calendar.DAY_OF_WEEK) + 5) % 7))) != 0;
    }

    /** 下一次触发时刻，严格晚于 now；一周内必定命中，永不返回 0。 */
    static long nextAt(long now, int hour, int minute, int daysMask) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, saneHour(hour));
        c.set(Calendar.MINUTE, saneMinute(minute));
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= now) c.add(Calendar.DAY_OF_MONTH, 1);
        int days = saneDays(daysMask);
        for (int i = 0; i < 8; i++) {
            if (daySelected(c, days)) return c.getTimeInMillis();
            c.add(Calendar.DAY_OF_MONTH, 1);
        }
        return c.getTimeInMillis();
    }

    /** 已经过去的那一次触发（守护节拍补发用）；一周内没有命中日时返回 0。 */
    static long previousAt(long now, int hour, int minute, int daysMask) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, saneHour(hour));
        c.set(Calendar.MINUTE, saneMinute(minute));
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() > now) c.add(Calendar.DAY_OF_MONTH, -1);
        int days = saneDays(daysMask);
        for (int i = 0; i < 8; i++) {
            if (daySelected(c, days)) return c.getTimeInMillis();
            c.add(Calendar.DAY_OF_MONTH, -1);
        }
        return 0L;
    }

    static boolean due(long now, long at) {
        return at > 0L && now >= at && now - at <= GRACE_MS;
    }

    static String dayLabel(int daysMask) {
        int days = saneDays(daysMask);
        if (days == ALL_DAYS) return T.s("每天");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if ((days & (1 << i)) == 0) continue;
            if (out.length() > 0) out.append(T.s("、"));
            out.append(T.s("周")).append(T.s(Rule.DAY_NAMES[i]));
        }
        return out.toString();
    }

    static String summary(boolean enabled, int hour, int minute, int daysMask, int minutes) {
        if (!enabled) return T.s("未开启");
        return T.f("%s %02d:%02d · %d 分钟", dayLabel(daysMask),
                saneHour(hour), saneMinute(minute), saneMinutes(minutes));
    }

    /** 「今天 21:00」/「12 月 15 日 07:30」：只用于界面说明下一次是什么时候。 */
    static String whenLabel(long at, long now) {
        Calendar a = Calendar.getInstance();
        a.setTimeInMillis(at);
        Calendar b = Calendar.getInstance();
        b.setTimeInMillis(now);
        String hm = String.format(Locale.US, "%02d:%02d",
                a.get(Calendar.HOUR_OF_DAY), a.get(Calendar.MINUTE));
        boolean today = a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
        if (today) return T.s("今天 ") + hm;
        return T.f("%d 月 %d 日 %s", a.get(Calendar.MONTH) + 1, a.get(Calendar.DAY_OF_MONTH), hm);
    }

    /* ==================== 存储 ==================== */

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return c != null && prefs(c).getBoolean(K_ENABLED, false);
    }

    static int hour(Context c) {
        return c == null ? DEFAULT_HOUR : saneHour(prefs(c).getInt(K_HOUR, DEFAULT_HOUR));
    }

    static int minute(Context c) {
        return c == null ? DEFAULT_MINUTE : saneMinute(prefs(c).getInt(K_MINUTE, DEFAULT_MINUTE));
    }

    static int minutes(Context c) {
        return c == null ? DEFAULT_MINUTES : saneMinutes(prefs(c).getInt(K_MINUTES, DEFAULT_MINUTES));
    }

    static int days(Context c) {
        return c == null ? ALL_DAYS : saneDays(prefs(c).getInt(K_DAYS, ALL_DAYS));
    }

    static String summary(Context c) {
        return summary(enabled(c), hour(c), minute(c), days(c), minutes(c));
    }

    static long nextAt(Context c, long now) {
        return nextAt(now, hour(c), minute(c), days(c));
    }

    /** 存配置并重排闹钟；写盘失败返回 false，界面要如实提示。 */
    static boolean save(Context c, boolean enabled, int hour, int minute, int minutes, int days) {
        if (c == null) return false;
        boolean ok = prefs(c).edit()
                .putBoolean(K_ENABLED, enabled)
                .putInt(K_HOUR, saneHour(hour))
                .putInt(K_MINUTE, saneMinute(minute))
                .putInt(K_MINUTES, saneMinutes(minutes))
                .putInt(K_DAYS, saneDays(days))
                .commit();
        if (ok) reschedule(c);
        return ok;
    }

    static boolean save(Context c, boolean enabled, int hour, int minute, int minutes) {
        return save(c, enabled, hour, minute, minutes, days(c));
    }

    /* ==================== 闹钟 ==================== */

    static Intent startIntent(Context c, int minutes, long at) {
        return new Intent(c, ToolboxActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                .putExtra("tool", "pomodoro")
                .putExtra(EXTRA_MINUTES, saneMinutes(minutes))
                .putExtra(EXTRA_AT, at);
    }

    /** 关掉旧闹钟，按当前配置排下一次；关闭状态只撤销不重排。 */
    static void reschedule(Context c) {
        if (c == null) return;
        AlarmManager manager = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (manager == null) return;
        PendingIntent old = alarmIntent(c, 0L);
        try { manager.cancel(old); } catch (RuntimeException ignored) { }
        if (!enabled(c)) return;
        long at = nextAt(c, System.currentTimeMillis());
        PendingIntent fire = alarmIntent(c, at);
        try {
            boolean exact = true;
            if (Build.VERSION.SDK_INT >= 31) {
                try { exact = manager.canScheduleExactAlarms(); } catch (Throwable ignored) { }
            }
            if (exact) {
                PendingIntent show = PendingIntent.getActivity(c, REQUEST_OPEN,
                        startIntent(c, minutes(c), at),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                manager.setAlarmClock(new AlarmManager.AlarmClockInfo(at, show), fire);
                return;
            }
        } catch (RuntimeException ignored) {
        }
        try {
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire);
        } catch (RuntimeException error) {
            try {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, fire);
            } catch (RuntimeException unavailable) {
                Log.w("afs.focus", "focus schedule unavailable", unavailable);
            }
        }
    }

    private static PendingIntent alarmIntent(Context c, long at) {
        Intent intent = new Intent(c, FocusScheduleReceiver.class)
                .setAction(ACTION)
                .setData(Uri.parse("afs-focus:schedule"))
                .putExtra(EXTRA_AT, at);
        return PendingIntent.getBroadcast(c, REQUEST, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 闹钟到点：先认领再启动，同一次触发只算一次。 */
    static void fireAt(Context c, long at) {
        if (c == null || !enabled(c)) return;
        if (!due(System.currentTimeMillis(), at)) return;
        synchronized (FocusSchedule.class) {
            SharedPreferences p = prefs(c);
            if (p.getLong(K_LAST_FIRED, 0L) >= at) return;
            if (!p.edit().putLong(K_LAST_FIRED, at).commit()) return;
        }
        int minutes = minutes(c);
        boolean opened = false;
        try {
            c.startActivity(startIntent(c, minutes, at));
            opened = true;
        } catch (RuntimeException error) {
            Log.w(Guard.TAG, "focus schedule start blocked: " + error.getClass().getSimpleName());
        }
        // 非设备所有者也拿不到悬浮窗时，系统会静默拦掉后台启动；补一条通知兜底。
        if (!opened || !RestReminderActivity.backgroundAllowed(c)) notifyDue(c, minutes, at);
    }

    /**
     * 守护节拍补发：ColorOS 偶尔会把整条闹钟吞掉，番茄钟不能就这么错过。
     * 只在容差窗口内补一次，且 {@link #fireAt} 的认领保证不会和闹钟重复。
     */
    static void sweep(Context c) {
        if (c == null || !enabled(c)) return;
        long now = System.currentTimeMillis();
        long at = previousAt(now, hour(c), minute(c), days(c));
        if (!due(now, at)) return;
        fireAt(c, at);
    }

    private static void notifyDue(Context c, int minutes, long at) {
        try {
            if (!TodoReminder.allowed(c)) return;
            NotificationManager manager = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) return;
            if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL,
                        T.s("定时专注"), NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription(T.s("到点提醒开始专注番茄钟"));
                channel.setShowBadge(true);
                manager.createNotificationChannel(channel);
            }
            PendingIntent open = PendingIntent.getActivity(c, REQUEST_OPEN,
                    startIntent(c, minutes, at),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
            builder.setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(T.s("定时专注到点了"))
                    .setContentText(T.f("点一下开始 %d 分钟专注", minutes))
                    .setSubText(T.s("番茄钟"))
                    .setContentIntent(open)
                    .setWhen(at)
                    .setCategory(Notification.CATEGORY_REMINDER)
                    .setPriority(Notification.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setVisibility(Notification.VISIBILITY_PUBLIC);
            manager.notify(NOTIFICATION_ID, builder.build());
        } catch (RuntimeException error) {
            Log.w(Guard.TAG, "focus schedule notify failed: " + error.getClass().getSimpleName());
        }
    }
}
