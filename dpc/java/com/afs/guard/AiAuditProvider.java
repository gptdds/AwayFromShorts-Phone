package com.afs.guard;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;

import java.util.Map;
import java.util.Set;

/**
 * Shell-only entry for AI-driven configuration changes.
 *
 * <p>The manifest protects this provider with {@code android.permission.DUMP}, so only
 * {@code adb shell} (or root) can call it. Every accepted patch is written through
 * {@link ExternalAdjustment}, which means one real change counts once and applies the
 * taboo penalty once.</p>
 *
 * <pre>
 * adb shell content call --uri content://com.afs.guard.ai/ --method apply \
 *   --arg '{"note":"AI/Codex","set":{"afs_time_window":{"start":480,"end":600}}}'
 * </pre>
 */
public final class AiAuditProvider extends ContentProvider {
    static final String AUTHORITY = "com.afs.guard.ai";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        Context c = getContext();
        if (c == null) {
            out.putString("result", "ERROR: no context");
            return out;
        }
        if ("stats".equals(method)) {
            out.putString("result", "OK");
            putStats(c, out);
            return out;
        }
        if ("state".equals(method)) {
            out.putString("result", "OK");
            out.putBoolean("master", MasterSwitch.enabled(c));
            out.putLong("auto_on_at", MasterSwitch.autoOnAt(c));
            out.putLong("auto_off_at", 0L);
            out.putInt("adjust_start", TimeWindow.start(c));
            out.putInt("adjust_end", TimeWindow.end(c));
            long tabooUntil = StudyGate.tabooUntil(c);
            out.putLong("taboo_until", tabooUntil);
            out.putBoolean("taboo_holding",
                    StudyGate.tabooHolding(GuardClock.now(c).getTimeInMillis(), tabooUntil));
            out.putInt("taboo_minutes", TabooPenalty.minutes(c));
            out.putBoolean("taboo_freeze", TabooPenalty.freezeEnabled(c));
            out.putBoolean("taboo_quota", TabooPenalty.quotaEnabled(c));
            out.putInt("taboo_items", TabooStore.read(c).items.size());
            out.putInt("penalty_entries", PenaltyStore.count(c));
            out.putInt("penalty_runs", AiAdjustmentStore.penaltyRuns(c));
            out.putLong("penalty_at", AiAdjustmentStore.penaltyAt(c));
            out.putLong("penalty_until", AiAdjustmentStore.penaltyUntil(c));
            out.putInt("penalty_cells", AiAdjustmentStore.penaltyCells(c));
            int goals = 0;
            int downGoals = 0;
            for (StudyStore.G goal : StudyStore.goals(c)) {
                if (goal == null) continue;
                goals++;
                if (goal.downTaboo) downGoals++;
            }
            out.putInt("goals_total", goals);
            out.putInt("goals_down_taboo", downGoals);
            out.putInt("checkin_hour", CheckinDay.hour(c));
            out.putInt("checkin_minute", CheckinDay.minute(c));
            out.putString("checkin_day", CheckinDay.today(c));
            out.putInt("pending_goals", StudyStore.pendingToday(c));
            long lastCheckinAt = 0L;
            String lastCheckinDate = "";
            for (StudyStore.Rec rec : StudyStore.recs(c)) {
                if (rec.ts > lastCheckinAt) {
                    lastCheckinAt = rec.ts;
                    lastCheckinDate = rec.date;
                }
            }
            out.putLong("last_checkin_at", lastCheckinAt);
            out.putString("last_checkin_date", lastCheckinDate);
            putStats(c, out);
            return out;
        }
        if (!"apply".equals(method)) {
            out.putString("result", "ERROR: unknown method");
            return out;
        }
        try {
            AiPatch patch = AiPatch.parse(arg);
            String before = ExternalAdjustment.snapshot(c);
            boolean written = write(c, patch);
            String source = patch.note.isEmpty() ? T.s("AI/外部") : patch.note;
            boolean changed = written && ExternalAdjustment.recordIfChanged(c, before, source);
            if (changed) {
                Guard.applyAsync(c);
                Guard.schedule(c);
                NetBlockService.reconcile(c);
            }
            out.putString("result", changed ? "CHANGED" : "NOOP");
            putStats(c, out);
        } catch (Exception error) {
            out.putString("result", "ERROR: " + error.getMessage());
        }
        return out;
    }

    private static boolean write(Context c, AiPatch patch) {
        Map<String, SharedPreferences.Editor> open = new java.util.LinkedHashMap<>();
        for (AiPatch.Op op : patch.ops) {
            SharedPreferences.Editor editor = open.get(op.file);
            if (editor == null) {
                editor = c.getSharedPreferences(op.file, Context.MODE_PRIVATE).edit();
                open.put(op.file, editor);
            }
            if (op.value == null) {
                editor.remove(op.key);
            } else if (op.value instanceof Boolean) {
                editor.putBoolean(op.key, (Boolean) op.value);
            } else if (op.value instanceof Integer) {
                editor.putInt(op.key, (Integer) op.value);
            } else if (op.value instanceof Long) {
                editor.putLong(op.key, (Long) op.value);
            } else if (op.value instanceof Float) {
                editor.putFloat(op.key, (Float) op.value);
            } else if (op.value instanceof Set) {
                @SuppressWarnings("unchecked")
                Set<String> values = (Set<String>) op.value;
                editor.putStringSet(op.key, values);
            } else {
                editor.putString(op.key, String.valueOf(op.value));
            }
        }
        boolean ok = true;
        for (SharedPreferences.Editor editor : open.values()) ok &= editor.commit();
        return ok;
    }

    private static void putStats(Context c, Bundle out) {
        out.putInt("today", AiAdjustmentStore.today(c));
        out.putInt("total", AiAdjustmentStore.total(c));
        out.putInt("week", AiAdjustmentStore.week(c));
        out.putString("week_start", AiAdjustmentStore.weekStart(c));
        out.putLong("auto_on_at", MasterSwitch.autoOnAt(c));
        out.putLong("auto_off_at", 0L);
        out.putString("last_source", AiAdjustmentStore.lastSource(c));
        out.putLong("last_at", AiAdjustmentStore.lastAt(c));
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
