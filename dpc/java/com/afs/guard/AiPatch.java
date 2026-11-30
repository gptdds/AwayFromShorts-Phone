package com.afs.guard;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A parsed configuration patch for the shell-only AI audit entry.
 *
 * <p>Only files and keys covered by {@link ProtectedConfig} may be written. That keeps the
 * channel from touching runtime ledgers, theme choices or study progress while still allowing
 * every blocking setting to be adjusted and counted.</p>
 */
final class AiPatch {
    static final class Op {
        final String file;
        final String key;
        /** {@code null} means remove the key. */
        final Object value;

        Op(String file, String key, Object value) {
            this.file = file;
            this.key = key;
            this.value = value;
        }
    }

    final List<Op> ops;
    final String note;

    private AiPatch(List<Op> ops, String note) {
        this.ops = Collections.unmodifiableList(ops);
        this.note = note;
    }

    static AiPatch parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IllegalArgumentException("empty patch");
        }
        JSONObject root;
        try {
            root = new JSONObject(raw);
        } catch (Exception error) {
            throw new IllegalArgumentException("invalid json");
        }
        String note = root.optString("note", "").trim();
        List<Op> ops = new ArrayList<>();
        collect(root.optJSONObject("set"), false, ops);
        collect(root.optJSONObject("remove"), true, ops);
        if (ops.isEmpty()) {
            throw new IllegalArgumentException("patch has no set/remove entries");
        }
        return new AiPatch(ops, note);
    }

    private static void collect(JSONObject spec, boolean remove, List<Op> out) {
        if (spec == null) return;
        Iterator<String> files = spec.keys();
        while (files.hasNext()) {
            String file = files.next();
            if (!ProtectedConfig.file(file)) {
                throw new IllegalArgumentException("file not audited: " + file);
            }
            JSONObject keys = spec.optJSONObject(file);
            if (keys == null) {
                throw new IllegalArgumentException("file must map to an object: " + file);
            }
            Iterator<String> names = keys.keys();
            while (names.hasNext()) {
                String key = names.next();
                if (!ProtectedConfig.allows(file, key)) {
                    throw new IllegalArgumentException("key not protected: " + file + "/" + key);
                }
                Object value = remove ? null : value(keys.opt(key));
                out.add(new Op(file, key, value));
            }
        }
    }

    private static Object value(Object raw) {
        if (raw == null || raw == JSONObject.NULL) return null;
        if (raw instanceof Boolean || raw instanceof Integer || raw instanceof Long
                || raw instanceof String) {
            return raw;
        }
        if (raw instanceof Double) {
            double number = (Double) raw;
            if (number == Math.rint(number) && number >= Integer.MIN_VALUE
                    && number <= Integer.MAX_VALUE) {
                return (int) number;
            }
            return (float) number;
        }
        if (raw instanceof JSONArray) {
            JSONArray array = (JSONArray) raw;
            Set<String> values = new LinkedHashSet<>();
            for (int i = 0; i < array.length(); i++) {
                Object item = array.opt(i);
                if (!(item instanceof String)) {
                    throw new IllegalArgumentException("string set items must be strings");
                }
                values.add((String) item);
            }
            return values;
        }
        throw new IllegalArgumentException("unsupported value type");
    }
}
