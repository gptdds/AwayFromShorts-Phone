package com.afs.guard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 总开关关闭 15 分钟后自动重新开启。
 *
 * <p>这是 App 自己的定时恢复，不是 AI/外部操作，不增加 AI 调整计数。</p>
 */
public final class MasterAutoOnReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        MasterSwitch.fireAutoOn(context);
    }
}
