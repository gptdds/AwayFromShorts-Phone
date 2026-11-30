package com.afs.guard;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * 手机端总开关。
 *
 * 关闭后暂时解除应用冻结、使用时限额、学习联动、断网、页面拦截、锁机和整机灰度；
 * 原有规则与名单全部保留。关闭必须在统一的「调整时段」内（或首次安装宽限期）执行；
 * 关闭后调整时段清零，重新开启不受时段限制。
 */
public final class MasterSwitch {

    static final String SP = "afs_master_switch";
    private static final String K_ENABLED = "enabled";
    private static final String K_DEFAULT_OFF_APPLIED = "default_off_applied";
    private static final String K_CODE_FORCE_OFF_1_92_25 = "code_force_off_1_92_25";
    private static final String K_CODE_FORCE_OFF_1_92_28 = "code_force_off_1_92_28";
    private static final String K_CODE_FORCE_OFF_1_92_29 = "code_force_off_1_92_29";
    private static final String K_CODE_FORCE_OFF_1_92_32 = "code_force_off_1_92_32";
    private static final String K_CODE_FORCE_OFF_1_92_40 = "code_force_off_1_92_40";
    private static final String K_CODE_FORCE_OFF_1_92_46 = "code_force_off_1_92_46";
    private static final String K_CODE_FORCE_OFF_1_92_59 = "code_force_off_1_92_59";
    private static final String K_CODE_FORCE_OFF_1_92_60 = "code_force_off_1_92_60";
    private static final String K_AUTO_ON_DUE = "auto_on_due";
    private static final String K_AUTO_OFF_DUE_LEGACY = "auto_off_due";
    private static final String K_AUTO_ON_RESET = "auto_on_reset_1_92_54";
    private static final int AUTO_ON_REQUEST = 1201;
    static final long AUTO_ON_MS = 15L * 60L * 1000L;
    static final int AUTO_ON_CANCEL = 0;
    static final int AUTO_ON_NONE = 1;
    static final int AUTO_ON_WAIT = 2;
    static final int AUTO_ON_FIRE = 3;

    private MasterSwitch() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    /**
     * 默认关闭。新安装直接是关；已安装用户第一次读取时也一次性落为关，
     * 之后仍可在设置页手动开启或关闭。
     */
    public static boolean enabled(Context c) {
        if (c == null) return false;
        SharedPreferences prefs = prefs(c);
        if (!prefs.getBoolean(K_DEFAULT_OFF_APPLIED, false)) {
            prefs.edit().putBoolean(K_ENABLED, false)
                    .putBoolean(K_DEFAULT_OFF_APPLIED, true).commit();
        }
        return prefs.getBoolean(K_ENABLED, false);
    }

    /** 当前能否修改总开关；时段外仍允许查看状态。 */
    public static boolean canEdit(Context c) {
        if (c == null) return false;
        // 关闭时调整时段已清零；此时允许随时重新开启，否则会把自己永久锁在外面。
        return !enabled(c) || TimeWindow.canEdit(c);
    }

    /** Backward-compatible name for callers compiled against the old gate. */
    public static boolean canDisable(Context c) {
        return canEdit(c);
    }

    /**
     * 修改总开关并立即落地。返回 false 表示当前时段不允许修改。
     * 这里再做一次闸门，避免以后新增入口绕过设置页的限制。
     */
    public static boolean setEnabled(Context c, boolean enabled) {
        if (c == null) return false;
        boolean current = enabled(c);
        if (!allowed(current, enabled, TimeWindow.on(c), Config.inGrace(c))) return false;
        boolean turningOn = !current && enabled;
        boolean turningOff = current && !enabled;
        Log.i(Guard.TAG, "master switch set " + enabled + " (was " + current + ")");
        if (!prefs(c).edit().putBoolean(K_ENABLED, enabled).commit()) {
            throw new IllegalStateException(T.s("总开关状态未能保存"));
        }

        if (enabled) {
            if (turningOn) {
                cancelAutoOn(c);
                TimeWindow.restoreDefaultForMasterOn(c);
            }
            Guard.ensureService(c);
            Guard.applyAsync(c);
            Guard.schedule(c);
            NetBlockService.reconcile(c);
        } else {
            if (turningOff) {
                TimeWindow.clearForMasterOff(c);
                scheduleAutoOn(c);
            }
            // 先排队解冻并撤销限制；停服务不会终止 Guard 的策略线程。
            Guard.applyAsync(c);
            NetBlockService.reconcile(c);
            Guard.cancelSchedules(c);
            c.stopService(new Intent(c, GuardService.class));
        }
        return true;
    }

    /**
     * Forces the master switch off for the shell-only maintenance entry.
     *
     * <p>This deliberately bypasses the adjustment-window check. The caller is
     * protected by {@code android.permission.DUMP} and must present the
     * explicit confirmation token, so this is not a UI-accessible bypass.
     * Like the normal close path, it schedules the 15-minute auto-on window.</p>
     */
    static boolean forceDisabled(Context c) {
        if (c == null) return false;
        if (!enabled(c)) {
            if (autoOnAt(c) <= 0L) scheduleAutoOn(c);
            return false;
        }
        if (!prefs(c).edit().putBoolean(K_ENABLED, false).commit()) {
            throw new IllegalStateException(T.s("总开关状态未能保存"));
        }
        TimeWindow.clearForMasterOff(c);
        Guard.applyAsync(c);
        NetBlockService.reconcile(c);
        Guard.cancelSchedules(c);
        c.stopService(new Intent(c, GuardService.class));
        scheduleAutoOn(c);
        return true;
    }

    /** 关闭总开关后开始 15 分钟倒计时；到点自动开启。 */
    static void scheduleAutoOn(Context c) {
        if (c == null) return;
        long due = autoOnDue(GuardClock.now(c).getTimeInMillis());
        if (!prefs(c).edit().putLong(K_AUTO_ON_DUE, due).commit()) {
            Log.w(Guard.TAG, "auto-on due not saved");
            return;
        }
        armAutoOn(c, due);
    }

    static long autoOnDue(long offAt) {
        return offAt + AUTO_ON_MS;
    }

    static long autoOnAt(Context c) {
        return c == null ? 0L : prefs(c).getLong(K_AUTO_ON_DUE, 0L);
    }

    /** 清掉自动开启倒计时（重新开启时调用）。 */
    static void cancelAutoOn(Context c) {
        if (c == null) return;
        prefs(c).edit().remove(K_AUTO_ON_DUE).apply();
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pending = PendingIntent.getBroadcast(
                    c, AUTO_ON_REQUEST, new Intent(c, MasterAutoOnReceiver.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.cancel(pending);
            pending.cancel();
        } catch (Throwable error) {
            Log.w(Guard.TAG, "auto-on cancel failed: " + error.getClass().getSimpleName());
        }
    }

    /** 旧版本 1.92.49~1.92.53 的「15 分钟自动关闭」残留只在升级后清一次。 */
    private static void applyAutoOnReset(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean(K_AUTO_ON_RESET, false)) return;
        if (p.edit().putBoolean(K_AUTO_ON_RESET, true).remove(K_AUTO_OFF_DUE_LEGACY).commit()) {
            Log.i(Guard.TAG, "legacy auto-off due cleared");
        }
    }

    static int autoOnAction(boolean enabled, long due, long now) {
        if (enabled) return AUTO_ON_CANCEL;
        if (due <= 0L) return AUTO_ON_NONE;
        if (now >= due) return AUTO_ON_FIRE;
        return AUTO_ON_WAIT;
    }

    /** 开机或进程重建后按当前状态恢复倒计时。 */
    static void rescheduleAutoOn(Context c) {
        if (c == null) return;
        applyAutoOnReset(c);
        long due = autoOnAt(c);
        long now = GuardClock.now(c).getTimeInMillis();
        switch (autoOnAction(enabled(c), due, now)) {
            case AUTO_ON_CANCEL:
                cancelAutoOn(c);
                break;
            case AUTO_ON_FIRE:
                fireAutoOn(c);
                break;
            case AUTO_ON_WAIT:
                armAutoOn(c, due);
                break;
            default:
                break;
        }
    }

    /** 到点自动开启总开关。 */
    static boolean fireAutoOn(Context c) {
        if (c == null) return false;
        long due = autoOnAt(c);
        if (due <= 0L) return false;
        long now = GuardClock.now(c).getTimeInMillis();
        if (now + 5000L < due) {
            armAutoOn(c, due);
            return false;
        }
        prefs(c).edit().remove(K_AUTO_ON_DUE).apply();
        if (enabled(c)) return false;
        boolean changed = setEnabled(c, true);
        if (changed) Log.i(Guard.TAG, "master switch auto-on");
        return changed;
    }

    private static void armAutoOn(Context c, long due) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pending = PendingIntent.getBroadcast(
                    c, AUTO_ON_REQUEST, new Intent(c, MasterAutoOnReceiver.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pending);
            } catch (Throwable first) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pending);
            }
        } catch (Throwable error) {
            Log.w(Guard.TAG, "auto-on alarm failed: " + error.getClass().getSimpleName());
        }
    }

    /**
     * One-shot upgrade migration: the next process start turns the master switch
     * off without shell/adb. It never runs again, so the switch stays usable.
     */
    static void applyCodeForceOff(Context c) {
        if (c == null) return;
        SharedPreferences p = prefs(c);
        // Set the marker before acting: forceDisabled() reads the clock, which would
        // re-enter this migration and recurse until the flag exists.
        for (String key : new String[]{K_CODE_FORCE_OFF_1_92_60,
                K_CODE_FORCE_OFF_1_92_59,
                K_CODE_FORCE_OFF_1_92_46, K_CODE_FORCE_OFF_1_92_40,
                K_CODE_FORCE_OFF_1_92_32,
                K_CODE_FORCE_OFF_1_92_29, K_CODE_FORCE_OFF_1_92_28,
                K_CODE_FORCE_OFF_1_92_25}) {
            if (p.getBoolean(key, false)) continue;
            if (!p.edit().putBoolean(key, true).commit()) {
                throw new IllegalStateException(T.s("总开关状态未能保存"));
            }
            String before = ExternalAdjustment.snapshot(c);
            boolean changed = forceDisabled(c);
            if (changed) {
                ExternalAdjustment.recordIfChanged(c, before, T.s("外部关闭总开关"));
                android.util.Log.i(Guard.TAG,
                        "code migration " + key + ": master switch forced off");
            }
        }
    }

    /**
     * 总开关与调整时段绑定的纯逻辑：关闭只允许在调整时段或安装宽限期内；
     * 从关打到开随时允许，因为关闭时调整时段已经清零。
     * 不改变状态时也允许，方便幂等调用。
     */
    static boolean allowed(boolean current, boolean requested, boolean inWindow, boolean grace) {
        return current == requested || !current || inWindow || grace;
    }
}
