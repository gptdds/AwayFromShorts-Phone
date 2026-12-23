package com.afs.guard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 定时专注到点：拉起番茄钟，并把下一次排上。开机/换时区由 {@link BootReceiver} 补排。 */
public final class FocusScheduleReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        if (!FocusSchedule.ACTION.equals(intent.getAction())) return;
        FocusSchedule.fireAt(context, intent.getLongExtra(FocusSchedule.EXTRA_AT, 0L));
        FocusSchedule.reschedule(context);
    }
}
