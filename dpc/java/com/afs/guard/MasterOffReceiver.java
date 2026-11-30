package com.afs.guard;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Shell-only maintenance entry for closing the master switch outside the
 * adjustment window.
 *
 * <p>The manifest protects this receiver with {@code android.permission.DUMP};
 * the extra confirmation token prevents an accidental broadcast from changing
 * the device.</p>
 */
public final class MasterOffReceiver extends BroadcastReceiver {
    public static final String ACTION = "com.afs.guard.MASTER_OFF";
    public static final String CONFIRM = "FORCE_MASTER_OFF";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())
                || !CONFIRM.equals(intent.getStringExtra("confirm"))) {
            setResultCode(Activity.RESULT_CANCELED);
            setResultData("Confirmation required");
            return;
        }
        try {
            String before = ExternalAdjustment.snapshot(context);
            boolean changed = MasterSwitch.forceDisabled(context);
            if (changed) {
                ExternalAdjustment.recordIfChanged(context, before, T.s("外部关闭总开关"));
            }
            setResultCode(Activity.RESULT_OK);
            setResultData(changed ? "AFS_MASTER_OFF_DONE" : "AFS_MASTER_ALREADY_OFF");
        } catch (RuntimeException error) {
            Log.w(Guard.TAG, "master off broadcast failed: " + error.getClass().getSimpleName());
            setResultCode(Activity.RESULT_CANCELED);
            setResultData("AFS_MASTER_OFF_FAILED: " + error.getClass().getSimpleName());
        }
    }
}
