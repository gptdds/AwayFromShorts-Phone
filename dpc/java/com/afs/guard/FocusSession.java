package com.afs.guard;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

/** 番茄钟专注会话在开机/重装后的恢复入口。 */
final class FocusSession {
    static final String SP = "afs_focus";
    static final String EXTRA_RESUME = "resume_focus";

    private FocusSession() {
    }

    static boolean resumeAfterBoot(Context c) {
        if (c == null) return false;
        SharedPreferences p;
        try {
            p = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        } catch (RuntimeException locked) {
            return false;
        }
        if (!FocusPlan.shouldResume(p.getInt("phase", FocusPlan.FOCUS),
                p.getBoolean("running", false), p.getBoolean("parked", false),
                p.getLong("endAt", 0L), System.currentTimeMillis())) {
            return false;
        }
        Intent intent = new Intent(c, ToolboxActivity.class)
                .putExtra("tool", "pomodoro")
                .putExtra(EXTRA_RESUME, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            c.startActivity(intent);
            return true;
        } catch (RuntimeException error) {
            Log.w(Guard.TAG, "focus resume blocked: " + error.getClass().getSimpleName());
            return false;
        }
    }
}
