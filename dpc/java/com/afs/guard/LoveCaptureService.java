package com.afs.guard;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * 拍照期间挂一个前台服务。
 *
 * <p>总开关关闭时 GuardService 不在，AFS 只是个普通后台进程；相机到前台后
 * 系统很容易把它回收，进程一死，相机就写不进 content:// 目标，回来只剩一张空图。
 * 这段短暂的前台服务只负责把进程按住，拍完立刻停。</p>
 */
public final class LoveCaptureService extends Service {
    static final String CHANNEL = "afs_love_capture";
    static final int NOTI_ID = 2401;

    static void hold(Context c) {
        if (c == null) return;
        try {
            Intent intent = new Intent(c, LoveCaptureService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(intent);
            else c.startService(intent);
        } catch (Throwable error) {
            android.util.Log.w(Guard.TAG, "love capture hold failed: "
                    + error.getClass().getSimpleName());
        }
    }

    static void release(Context c) {
        if (c == null) return;
        try { c.stopService(new Intent(c, LoveCaptureService.class)); }
        catch (Throwable ignored) { }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try { startForeground(NOTI_ID, build()); }
        catch (Throwable error) {
            android.util.Log.w(Guard.TAG, "love capture foreground failed: "
                    + error.getClass().getSimpleName());
        }
        return START_NOT_STICKY;
    }

    private Notification build() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        T.s("拍照保护"), NotificationManager.IMPORTANCE_MIN);
                ch.setShowBadge(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        return b.setContentTitle(T.s("正在领取热爱卡"))
                .setContentText(T.s("拍完自动结束"))
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setOngoing(true)
                .build();
    }
}
