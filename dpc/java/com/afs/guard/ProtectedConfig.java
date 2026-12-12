package com.afs.guard;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Canonical fingerprint of every protected enforcement setting.
 *
 * <p>Only configuration that can tighten or relax blocking belongs here. Runtime
 * ledgers, hit counters, heartbeats and cached status are deliberately excluded:
 * writing them is not an adjustment and must not increase the AI/external count.</p>
 */
final class ProtectedConfig {
    private static final String[] FILES = {
            "afs_guard",
            "afs_daily_quota",
            "afs_time_window",
            "afs_net_window",
            "afs_master_switch",
            "afs_temporary_pardon",
            "afs_taboo",
            "afs_learning_link",
            "afs_study_span",
            "afs_netblock",
            "afs_usage_quota",
            "afs_screen_on_limit",
            "afs_day_boundary",
            "afs_checkin_day",
            "afs_alert",
            "afs_page",
            "afs_keyword",
            "afs_keygate",
            "afs_unlock",
            "afs_lock",
            "afs_focus",
            "afs_lan_quota",
    };

    private ProtectedConfig() {
    }

    /** True when the file name belongs to the protected configuration set. */
    static boolean file(String name) {
        if (name == null) return false;
        for (String file : FILES) if (file.equals(name)) return true;
        return false;
    }

    static String snapshot(Context c) {
        StringBuilder out = new StringBuilder();
        for (String file : FILES) {
            Map<String, ?> values = c.getSharedPreferences(file, Context.MODE_PRIVATE).getAll();
            out.append(encodePrefs(file, values));
        }
        String study = StudyStore.protectedGoals(c);
        out.append("study.json\n").append(study.length()).append(':').append(study);
        return out.toString();
    }

    /** Stable, key-sorted encoding used by both the app and the offline tests. */
    static String encodePrefs(String file, Map<String, ?> values) {
        TreeMap<String, Object> picked = new TreeMap<>();
        if (values != null) {
            for (Map.Entry<String, ?> entry : values.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (key != null && value != null && allows(file, key)) picked.put(key, value);
            }
        }
        StringBuilder out = new StringBuilder(file).append('\n');
        for (Map.Entry<String, Object> entry : picked.entrySet()) {
            String value = encodeValue(entry.getValue());
            out.append(entry.getKey()).append('=').append(value.length())
                    .append(':').append(value).append('\n');
        }
        return out.toString();
    }

    static boolean allows(String file, String key) {
        if (file == null || key == null) return false;
        switch (file) {
            case "afs_guard":
                return oneOf(key, "rules", "last_rule", "freeze_slots",
                        "freeze_weekday_disabled_mask", "freeze_weekday_pause_scopes");
            case "afs_daily_quota":
                return key.equals("config");
            case "afs_time_window":
                return oneOf(key, "start", "end", "cleared");
            case "afs_net_window":
                return oneOf(key, "start", "end", "follow_freeze_window");
            case "afs_master_switch":
                return key.equals("enabled");
            case "afs_temporary_pardon":
                return oneOf(key, "package", "packages", "start_at", "end_at",
                        "day_start_at", "day_end_at", "start", "end",
                        "start_minute", "end_minute", "days");
            case "afs_taboo":
                return oneOf(key, "items", "penalty_min", "penalty_freeze", "penalty_quota");
            case "afs_learning_link":
                return key.startsWith("memory:") || key.startsWith("bind_")
                        || oneOf(key, "quiz_enabled", "quiz_target");
            case "afs_study_span":
                return oneOf(key, "start", "end");
            case "afs_netblock":
                return oneOf(key, "on", "pkgs", "proxy_mode", "fallback_mode", "fallback_pkgs");
            case "afs_usage_quota":
                return key.equals("limits");
            case "afs_screen_on_limit":
                return oneOf(key, "enabled", "minutes");
            case "afs_day_boundary":
                return oneOf(key, "reset_hour", "reset_minute", "unified_0am",
                        "pending_hour", "pending_minute", "pending_at");
            case "afs_checkin_day":
                return oneOf(key, "hour", "minute");
            case "afs_alert":
                return oneOf(key, "freeze_warn_on", "freeze_warn_minutes");
            case "afs_page":
                return oneOf(key, "on", "rules", "silent");
            case "afs_keyword":
                return oneOf(key, "on", "words", "targets");
            case "afs_keygate":
                return oneOf(key, "on", "minutes", "pkgs");
            case "afs_unlock":
                return oneOf(key, "enabled", "secret");
            case "afs_lock":
                return oneOf(key, "periodic", "from", "to", "period", "lock",
                        "app_on", "app_limit", "app_lock", "app_targets", "keys");
            case "afs_focus":
                return key.equals(FocusAllowlist.KEY);
            case "afs_lan_quota":
                return oneOf(key, "enabled", "host", "port", "token", "group", "groupName",
                        "bindings", "minutes");
            default:
                return false;
        }
    }

    static String encodeValue(Object value) {
        if (value == null) return "null";
        if (value instanceof Set) {
            List<String> sorted = new ArrayList<>();
            for (Object item : (Set<?>) value) sorted.add(String.valueOf(item));
            Collections.sort(sorted);
            StringBuilder out = new StringBuilder("set{");
            for (String item : sorted) out.append(item.length()).append(':').append(item).append(';');
            return out.append('}').toString();
        }
        if (value instanceof Boolean) return "b:" + value;
        if (value instanceof Integer) return "i:" + value;
        if (value instanceof Long) return "l:" + value;
        if (value instanceof Float) return "f:" + value;
        String text = String.valueOf(value);
        return "s:" + text.length() + ":" + text;
    }

    private static boolean oneOf(String value, String... allowed) {
        for (String item : allowed) if (item.equals(value)) return true;
        return false;
    }
}
