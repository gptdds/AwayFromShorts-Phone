package com.afs.guard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 寮€鏈?/ 閲嶈鍚庨噸鏂拌惤涓€閬嶇姸鎬佸苟閲嶆帓闂归挓銆? *
 * 鈽?杩欐潯閾捐矾蹇呴』閫氾細pm install -r 鍜岄噸鍚兘浼氭竻鎺?AlarmManager 閲岀殑闂归挓锛? * 浠ュ墠 receiver 鍐欑殑鏄?exported=false锛岀郴缁熷箍鎾繘涓嶆潵 鈥斺€?缁撴灉闂归挓姘歌繙涓嶆帓锛? * 鍙湁鐢ㄦ埛鎵嬪姩鎵撳紑 App 閭ｄ竴鍒绘墠鍐诲緱涓娿€? */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        GuardClock.pin(ctx);
        // 定时专注的闹钟和冻结闹钟互相独立：总开关关掉时番茄钟定时仍要保留。
        try { FocusSchedule.reschedule(ctx); } catch (RuntimeException ignored) { }
        MasterSwitch.rescheduleAutoOn(ctx);
        String action = intent == null ? "null" : intent.getAction();
        if (isBootLike(action)) FocusSession.resumeAfterBoot(ctx);
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) ctx.getSharedPreferences("afs_health",Context.MODE_PRIVATE).edit().putLong("boot_at",System.currentTimeMillis()).apply();
        Log.i(Guard.TAG, "BootReceiver: " + action);
        if (!MasterSwitch.enabled(ctx)) {
            Guard.cancelSchedules(ctx);
            NetBlockService.reconcile(ctx);
            return;
        }
        Guard.applyAsync(ctx);
        Guard.schedule(ctx);
        Guard.ensureService(ctx);
    }

    private static boolean isBootLike(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || "com.htc.intent.action.QUICKBOOT_POWERON".equals(action);
    }
}
