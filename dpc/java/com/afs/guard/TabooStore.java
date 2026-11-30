package com.afs.guard;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Canonical storage for every configurable taboo-card rule.
 *
 * <p>The four fields below are the complete cross-device contract. Runtime ledgers
 * (claim history, declines and penalty schedules) deliberately stay outside this class.</p>
 */
final class TabooStore {
    static final String KEY_ITEMS = "items";
    static final String KEY_MINUTES = "penalty_min";
    static final String KEY_FREEZE = "penalty_freeze";
    static final String KEY_QUOTA = "penalty_quota";
    static final int MAX_MINUTES = 24 * 60;

    private TabooStore() {
    }

    static final class Config {
        final List<String> items;
        final int minutes;
        final boolean freeze;
        final boolean quota;

        Config(List<String> items, int minutes, boolean freeze, boolean quota) {
            this.items = Collections.unmodifiableList(new ArrayList<String>(items));
            this.minutes = minutes;
            this.freeze = freeze;
            this.quota = quota;
        }

        JSONObject toJson() {
            JSONObject out = new JSONObject();
            try {
                JSONArray array = new JSONArray();
                for (String item : items) array.put(item);
                out.put(KEY_ITEMS, array);
                out.put(KEY_MINUTES, minutes);
                out.put(KEY_FREEZE, freeze);
                out.put(KEY_QUOTA, quota);
            } catch (Exception error) {
                throw new IllegalStateException("禁忌卡配置无法序列化", error);
            }
            return out;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(StudyGate.TABOO_SP, Context.MODE_PRIVATE);
    }

    static Config read(Context c) {
        SharedPreferences prefs = prefs(c);
        return new Config(
                items(prefs.getString(KEY_ITEMS, "[]")),
                clampMinutes(prefs.getInt(KEY_MINUTES, PenaltyStore.DEFAULT_TABOO_MIN)),
                prefs.getBoolean(KEY_FREEZE, true),
                prefs.getBoolean(KEY_QUOTA, true));
    }

    static JSONObject exportConfig(Context c) {
        return read(c).toJson();
    }

    static Config parse(JSONObject source) {
        JSONObject json = source == null ? new JSONObject() : source;
        return new Config(
                items(json.opt(KEY_ITEMS)),
                clampMinutes(json.has(KEY_MINUTES)
                        ? json.optInt(KEY_MINUTES, PenaltyStore.DEFAULT_TABOO_MIN)
                        : PenaltyStore.DEFAULT_TABOO_MIN),
                json.has(KEY_FREEZE) ? json.optBoolean(KEY_FREEZE, true) : true,
                json.has(KEY_QUOTA) ? json.optBoolean(KEY_QUOTA, true) : true);
    }

    /**
     * Imports only fields present in the payload, so older peers can still publish
     * a partial taboo object without clearing rules they do not know about.
     */
    static boolean importConfig(Context c, JSONObject source) {
        if (source == null) return false;
        SharedPreferences prefs = prefs(c);
        SharedPreferences.Editor edit = prefs.edit();
        boolean changed = false;
        if (source.has(KEY_ITEMS)) {
            String next = itemsJson(items(source.opt(KEY_ITEMS)));
            if (!next.equals(prefs.getString(KEY_ITEMS, "[]"))) {
                edit.putString(KEY_ITEMS, next);
                changed = true;
            }
        }
        if (source.has(KEY_MINUTES)) {
            int next = clampMinutes(source.optInt(KEY_MINUTES,
                    PenaltyStore.DEFAULT_TABOO_MIN));
            if (next != prefs.getInt(KEY_MINUTES, PenaltyStore.DEFAULT_TABOO_MIN)) {
                edit.putInt(KEY_MINUTES, next);
                changed = true;
            }
        }
        if (source.has(KEY_FREEZE)) {
            boolean next = source.optBoolean(KEY_FREEZE, true);
            if (next != prefs.getBoolean(KEY_FREEZE, true)) {
                edit.putBoolean(KEY_FREEZE, next);
                changed = true;
            }
        }
        if (source.has(KEY_QUOTA)) {
            boolean next = source.optBoolean(KEY_QUOTA, true);
            if (next != prefs.getBoolean(KEY_QUOTA, true)) {
                edit.putBoolean(KEY_QUOTA, next);
                changed = true;
            }
        }
        if (!changed) return false;
        if (!edit.commit()) throw new IllegalStateException("禁忌卡配置未能保存");
        Hub.markConfigDirty(c);
        return true;
    }

    static void saveItems(Context c, List<String> values) {
        save(c, KEY_ITEMS, itemsJson(values));
    }

    static void saveMinutes(Context c, int minutes) {
        save(c, KEY_MINUTES, clampMinutes(minutes));
    }

    static void saveSwitch(Context c, String key, boolean enabled) {
        if (!KEY_FREEZE.equals(key) && !KEY_QUOTA.equals(key)) {
            throw new IllegalArgumentException("未知的禁忌开关");
        }
        save(c, key, enabled);
    }

    private static void save(Context c, String key, Object value) {
        SharedPreferences prefs = prefs(c);
        SharedPreferences.Editor edit = prefs.edit();
        if (KEY_ITEMS.equals(key)) {
            String next = String.valueOf(value);
            if (next.equals(prefs.getString(key, "[]"))) return;
            edit.putString(key, next);
        } else if (KEY_MINUTES.equals(key)) {
            int next = (Integer) value;
            if (next == prefs.getInt(key, PenaltyStore.DEFAULT_TABOO_MIN)) return;
            edit.putInt(key, next);
        } else {
            boolean next = (Boolean) value;
            if (next == prefs.getBoolean(key, true)) return;
            edit.putBoolean(key, next);
        }
        if (!edit.commit()) throw new IllegalStateException("禁忌卡配置未能保存");
        Hub.markConfigDirty(c);
    }

    static int clampMinutes(int minutes) {
        if (minutes <= 0) return PenaltyStore.DEFAULT_TABOO_MIN;
        return Math.min(MAX_MINUTES, minutes);
    }

    static List<String> items(Object raw) {
        List<Object> values = new ArrayList<Object>();
        if (raw instanceof JSONArray) {
            JSONArray array = (JSONArray) raw;
            for (int i = 0; i < array.length(); i++) values.add(array.opt(i));
        } else if (raw instanceof String) {
            try {
                JSONArray array = new JSONArray((String) raw);
                for (int i = 0; i < array.length(); i++) values.add(array.opt(i));
            } catch (Exception ignored) {
                // Runtime/legacy readers treat malformed JSON as "no cards", not one card
                // whose name happens to be a broken JSON string.
            }
        } else if (raw instanceof Iterable) {
            for (Object value : (Iterable<?>) raw) values.add(value);
        }
        LinkedHashSet<String> unique = new LinkedHashSet<String>();
        for (Object value : values) {
            if (value == null || value == JSONObject.NULL) continue;
            String text = String.valueOf(value).trim();
            if (!text.isEmpty()) unique.add(text);
        }
        return new ArrayList<String>(unique);
    }

    static List<String> items(String json) {
        return items((Object) json);
    }

    private static String itemsJson(List<String> values) {
        JSONArray array = new JSONArray();
        for (String value : items(values)) array.put(value);
        return array.toString();
    }

    /** Deterministic comparison for no-op detection and offline tests. */
    static String canonical(JSONObject value) {
        Config config = parse(value);
        return config.minutes + "|" + config.freeze + "|" + config.quota + "|"
                + itemsJson(config.items);
    }
}
