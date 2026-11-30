package com.afs.guard;

import java.util.Set;

/** The shell-only AI entry must accept only protected configuration. */
final class AiPatchTest {
    private static int checks;

    private static void ok(boolean condition, String what) {
        checks++;
        if (!condition) throw new AssertionError(what);
    }

    private static void eq(Object want, Object got, String what) {
        checks++;
        if (want == null ? got != null : !want.equals(got)) {
            throw new AssertionError(what + ": want " + want + " got " + got);
        }
    }

    private static void fails(String raw, String what) {
        checks++;
        try {
            AiPatch.parse(raw);
            throw new AssertionError(what + ": expected rejection");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }

    private static AiPatch.Op find(AiPatch patch, String file, String key) {
        for (AiPatch.Op op : patch.ops) {
            if (op.file.equals(file) && op.key.equals(key)) return op;
        }
        throw new AssertionError("missing op " + file + "/" + key);
    }

    public static void main(String[] args) {
        AiPatch patch = AiPatch.parse("{\"note\":\"AI/Codex\","
                + "\"set\":{\"afs_time_window\":{\"start\":480,\"end\":600},"
                + "\"afs_master_switch\":{\"enabled\":true},"
                + "\"afs_netblock\":{\"pkgs\":[\"com.b\",\"com.a\"]}},"
                + "\"remove\":{\"afs_alert\":{\"freeze_warn_on\":true}}}");
        eq("AI/Codex", patch.note, "note is kept");
        eq(5, patch.ops.size(), "all operations parsed");

        AiPatch.Op start = find(patch, "afs_time_window", "start");
        eq(480, start.value, "integer value");

        AiPatch.Op end = find(patch, "afs_time_window", "end");
        eq(600, end.value, "end minute");

        AiPatch.Op enabled = find(patch, "afs_master_switch", "enabled");
        eq(Boolean.TRUE, enabled.value, "boolean value");

        AiPatch.Op pkgs = find(patch, "afs_netblock", "pkgs");
        ok(pkgs.value instanceof Set, "array becomes string set");
        eq(2, ((Set<?>) pkgs.value).size(), "string set size");

        AiPatch.Op removed = find(patch, "afs_alert", "freeze_warn_on");
        eq(null, removed.value, "remove entry has no value");

        fails("{}", "empty patch");
        fails("", "blank patch");
        fails("not json", "invalid json");
        fails("{\"set\":{\"afs_secret\":{\"x\":1}}}", "unknown file");
        fails("{\"set\":{\"afs_netblock\":{\"beat\":1}}}", "runtime key");
        fails("{\"set\":{\"afs_master_switch\":{\"default_off_applied\":true}}}",
                "migration flag");
        fails("{\"set\":{\"afs_master_switch\":true}}", "file must map to object");
        fails("{\"set\":{\"afs_netblock\":{\"pkgs\":[1]}}}", "set items must be strings");

        AiPatch noNote = AiPatch.parse("{\"remove\":{\"afs_taboo\":{\"items\":true}}}");
        eq("", noNote.note, "missing note is empty");

        System.out.println("AI patch: " + checks + " checks passed");
    }
}
