package com.afs.guard;

import android.content.Context;
import android.util.Log;

/**
 * Detects a real external change and applies the taboo-card consequence exactly once.
 *
 * <p>Callers snapshot before importing/pulling a configuration, then call
 * {@link #recordIfChanged(Context, String, String)} after the write. A no-op sync does not
 * increase the counter and does not add a penalty.</p>
 */
final class ExternalAdjustment {
    /** One audited write operation. */
    interface Action {
        void run() throws Exception;
    }

    private ExternalAdjustment() {
    }

    static String snapshot(Context c) {
        try {
            return ProtectedConfig.snapshot(c);
        } catch (RuntimeException error) {
            return "";
        }
    }

    /**
     * Runs one external write against the same snapshot/count/penalty entry.
     *
     * <p>Every AI, shell, cloud or restore path should use this instead of
     * hand-rolling its own before/after check.</p>
     */
    static boolean around(Context c, String source, Action action) throws Exception {
        String before = snapshot(c);
        action.run();
        return recordIfChanged(c, before, source);
    }

    /** Returns true when the configuration actually changed. */
    static boolean recordIfChanged(Context c, String before, String source) {
        String after = snapshot(c);
        if (after.equals(before)) return false;
        long now = GuardClock.now(c).getTimeInMillis();
        try {
            AiAdjustmentStore.record(c, source);
        } catch (RuntimeException error) {
            Log.w(Guard.TAG, "AI adjustment count failed: " + error.getClass().getSimpleName());
        }
        try {
            TabooPenalty.Result result = TabooPenalty.apply(c, now);
            AiAdjustmentStore.recordPenalty(c, now, result.until, result.quotaCells);
            Hub.markConfigDirty(c);
            Log.i(Guard.TAG, "external adjustment: " + source + " " + result.freezeText()
                    + result.quotaText() + " → until=" + result.until);
        } catch (RuntimeException error) {
            Log.w(Guard.TAG, "external adjustment penalty failed: "
                    + error.getClass().getSimpleName());
        }
        return true;
    }
}
