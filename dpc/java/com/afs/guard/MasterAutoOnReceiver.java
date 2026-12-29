package com.afs.guard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 旧版「关闭 15 分钟后自动重新开启」的闹钟入口，现在只负责清理遗留闹钟。
 */
public final class MasterAutoOnReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        MasterSwitch.cancelAutoOn(context);
    }
}
