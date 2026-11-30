package com.afs.guard;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

/** 专注锁定期间允许打开的重要应用；名单只能在调整时段内修改。 */
final class FocusAllowlist {
    static final String SP = "afs_focus";
    static final String KEY = "allow_packages";

    private FocusAllowlist() {
    }

    static List<String> packages(Context c) {
        if (c == null) return new ArrayList<>();
        SharedPreferences p = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
        return read(p.getAll().get(KEY), c.getPackageName());
    }

    /** 兼容 UI/备份写入的 JSON 字符串，以及 AI 审计入口写入的字符串集合。 */
    static List<String> read(Object raw, String self) {
        if (raw instanceof Collection) {
            List<String> values = new ArrayList<>();
            for (Object item : (Collection<?>) raw) {
                if (item instanceof String) values.add((String) item);
            }
            return normalize(values, self);
        }
        if (raw instanceof String) return normalize(decode((String) raw), self);
        return new ArrayList<>();
    }

    static void save(Context c, Collection<String> packages) {
        if (c == null) throw new IllegalArgumentException("context");
        if (!canEdit(c)) {
            throw new IllegalStateException(T.f(
                    "专注重要应用只能在调整时段 %s 内修改", TimeWindow.label(c)));
        }
        List<String> normalized = normalize(packages, c.getPackageName());
        JSONArray out = new JSONArray();
        for (String pkg : normalized) out.put(pkg);
        if (!c.getSharedPreferences(SP, Context.MODE_PRIVATE).edit()
                .putString(KEY, out.toString()).commit()) {
            throw new IllegalStateException(T.s("专注重要应用未能保存"));
        }
    }

    static boolean canEdit(Context c) {
        return c != null && TimeWindow.canEdit(c);
    }

    static List<String> lockPackages(Context c) {
        return lockPackages(c == null ? "" : c.getPackageName(), packages(c));
    }

    static List<String> lockPackages(String self, Collection<String> packages) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (self != null && !self.trim().isEmpty()) out.add(self.trim());
        out.addAll(normalize(packages, self));
        return new ArrayList<>(out);
    }

    static List<String> normalize(Collection<String> packages, String self) {
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        if (packages != null) {
            for (String pkg : packages) {
                if (pkg == null) continue;
                String value = pkg.trim();
                if (value.isEmpty()) continue;
                if (self != null && value.equals(self.trim())) continue;
                unique.add(value);
            }
        }
        List<String> out = new ArrayList<>(unique);
        Collections.sort(out);
        return out;
    }

    static String encode(Collection<String> packages) {
        JSONArray out = new JSONArray();
        if (packages != null) for (String pkg : packages) out.put(pkg);
        return out.toString();
    }

    static List<String> decode(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new ArrayList<>();
        try {
            JSONArray array = new JSONArray(raw);
            List<String> values = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                String value = array.optString(i, "");
                if (!value.isEmpty()) values.add(value);
            }
            return normalize(values, null);
        } catch (JSONException bad) {
            return new ArrayList<>();
        }
    }
}
